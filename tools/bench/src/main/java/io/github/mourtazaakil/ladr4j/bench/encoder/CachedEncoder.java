/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.jspecify.annotations.Nullable;

/**
 * Persists the vectors of another encoder in a file, in the format of the package documentation, so that a text is
 * encoded once for all the runs that use the file.
 *
 * <p>Memory holds only keys and offsets, 40 to 80 bytes per vector. Thread-safe: lookups run concurrently, misses are
 * encoded and appended one batch at a time.
 */
public final class CachedEncoder implements Encoder, AutoCloseable {

    private static final byte PASSAGE_KIND = 0;
    private static final byte QUERY_KIND = 1;

    private final VectorFile vectors;
    private final MissComputer misses;

    private CachedEncoder(
            VectorFile vectors, Supplier<? extends Encoder> opener, boolean ownsDelegate, @Nullable Encoder delegate) {
        this.vectors = vectors;
        this.misses = new MissComputer(vectors, opener, ownsDelegate, delegate);
    }

    /**
     * Opens or creates the cache in a file written for the same encoder; a partial last entry is dropped.
     *
     * @param delegate the encoder that computes the vectors that are not in the file
     * @param file the cache file; its parent directories are created
     * @param encoderId identifies the model of the delegate, so vectors of different models never mix
     * @return the open cache, to close when done
     * @throws IllegalArgumentException if the file is not a cache or was written for another dimension, similarity or
     *     encoder identifier
     * @throws UncheckedIOException if the file cannot be read or written
     */
    public static CachedEncoder open(Encoder delegate, Path file, String encoderId) {
        Objects.requireNonNull(delegate, "delegate");
        return open(() -> delegate, false, file, encoderId);
    }

    /**
     * Like {@link #open(Encoder, Path, String)}, but opens the encoder only when a vector is missing, or the file is new.
     *
     * <p>The encoder, a model costing hundreds of mebibytes of native memory, is closed with this cache if it is
     * {@link AutoCloseable}.
     *
     * @param opener opens the encoder; called at most once
     * @param file the cache file; its parent directories are created
     * @param encoderId identifies the model of the encoder
     * @return the open cache, to close when done
     */
    public static CachedEncoder openLazily(Supplier<? extends Encoder> opener, Path file, String encoderId) {
        Objects.requireNonNull(opener, "opener");
        return open(opener, true, file, encoderId);
    }

    private static CachedEncoder open(
            Supplier<? extends Encoder> opener, boolean ownsDelegate, Path file, String encoderId) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(encoderId, "encoderId");
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            FileChannel channel = FileChannel.open(
                    file, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
            try {
                return load(opener, ownsDelegate, channel, file, encoderId);
            } catch (IOException | RuntimeException e) {
                try {
                    channel.close();
                } catch (IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
                throw e;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open the vector cache " + file, e);
        }
    }

    private static CachedEncoder load(
            Supplier<? extends Encoder> opener, boolean ownsDelegate, FileChannel channel, Path file, String encoderId)
            throws IOException {
        if (channel.size() == 0) {
            Encoder delegate = opener.get();
            try {
                return new CachedEncoder(
                        VectorFile.create(channel, file, delegate, encoderId), opener, ownsDelegate, delegate);
            } catch (IOException | RuntimeException e) {
                if (ownsDelegate) {
                    MissComputer.closeAfterFailure(delegate, e);
                }
                throw e;
            }
        }
        VectorFile vectors = VectorFile.open(channel, file, encoderId);
        Encoder delegate = ownsDelegate ? null : opener.get();
        if (delegate != null) {
            vectors.requireMatch(delegate);
        }
        return new CachedEncoder(vectors, opener, ownsDelegate, delegate);
    }

    @Override
    public int dimension() {
        return vectors.dimension();
    }

    @Override
    public VectorSimilarityFunction similarity() {
        return vectors.similarity();
    }

    /**
     * Returns the vector of a query, computed by the delegate only if the cache does not hold it.
     *
     * @param query the query text
     * @return a copy of the vector, which the caller may modify
     */
    @Override
    public float[] encodeQuery(String query) {
        Objects.requireNonNull(query, "query");
        return lookup(QUERY_KIND, List.of(query), (encoder, misses) -> List.of(encoder.encodeQuery(misses.get(0))))
                .get(0);
    }

    /**
     * Returns the vectors of passages; the passages that the cache does not hold are encoded together, in one call to
     * the delegate.
     *
     * @param passages the texts to encode
     * @return one vector per passage in the same order, copies that the caller may modify
     */
    @Override
    public List<float[]> encodePassages(List<String> passages) {
        Objects.requireNonNull(passages, "passages");
        return lookup(PASSAGE_KIND, passages, Encoder::encodePassages);
    }

    /**
     * Returns the number of vectors computed by the delegate since this cache was opened.
     *
     * @return the count, zero when everything was served from the file
     */
    public long computedVectors() {
        return misses.computedVectors();
    }

    /**
     * Returns the time spent in the delegate since this cache was opened.
     *
     * @return the wall-clock time of the delegate calls, summed over threads
     */
    public Duration computingTime() {
        return misses.computingTime();
    }

    /**
     * Forces the vectors to disk and closes the file; closing again does nothing. The encoder given to {@link #open(Encoder, Path, String)} is not
     * closed: its owner closes it. The encoder opened by {@link #openLazily(Supplier, Path, String)} is closed if it
     * was opened.
     *
     * @throws UncheckedIOException if the data cannot be forced to disk
     * @throws IllegalStateException if the encoder cannot be closed
     */
    @Override
    public void close() {
        misses.close();
    }

    private List<float[]> lookup(
            byte kind, List<String> texts, BiFunction<Encoder, List<String>, List<float[]>> computer) {
        CacheKey[] keys = texts.stream().map(text -> CacheKey.of(kind, text)).toArray(CacheKey[]::new);
        float[][] found = new float[keys.length][];
        boolean complete = true;
        for (int i = 0; i < keys.length; i++) {
            int entry = vectors.find(keys[i]);
            if (entry >= 0) {
                found[i] = vectors.read(entry);
            } else {
                complete = false;
            }
        }
        if (!complete) {
            misses.fill(texts, keys, found, computer);
        }
        return Arrays.asList(found);
    }
}
