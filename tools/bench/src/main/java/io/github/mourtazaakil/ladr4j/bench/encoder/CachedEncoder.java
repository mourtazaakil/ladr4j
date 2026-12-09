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
 * Persists the vectors of another encoder in a file, so that a text is encoded once for all the runs that use the file.
 *
 * <p>Encoding dominates the cost of indexing a dataset on a CPU, whatever the index that stores the vectors: with this
 * cache, re-indexing a dataset or a subset of it costs only the work of the index, and a benchmark that encodes every
 * query beforehand keeps the encoding out of the latencies.
 *
 * <p>The file format is described in the package documentation. The same text has two vectors, one as a passage and one
 * as a query, as models that prefix them differently need.
 *
 * <p>Only the keys and the offsets of the entries are held in memory, between 40 and 80 bytes per vector; a vector is
 * read from the file when needed. Instances are thread-safe: lookups run concurrently, and the texts that are not in the cache
 * are encoded and appended one batch at a time.
 *
 * <p>A cache can open its encoder lazily, see {@link #openLazily(Supplier, Path, String)}: a model costs hundreds of
 * mebibytes of native memory, which a run that finds every vector in the file never needs to pay.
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
     * Opens the cache stored in a file, creating the file if it does not exist.
     *
     * <p>An existing file must have been written for the same encoder: same dimension, same similarity function and
     * same identifier. A partial last entry, left by a crash, is dropped.
     *
     * @param delegate the encoder that computes the vectors that are not in the file
     * @param file the cache file; its parent directories are created
     * @param encoderId identifies the model of the delegate, for example its name; vectors of another identifier are
     *     never mixed with these
     * @return the open cache, to close when done
     * @throws IllegalArgumentException if the file is not a cache, or was written for another dimension, similarity
     *     function or encoder identifier
     * @throws UncheckedIOException if the file cannot be read or written
     */
    public static CachedEncoder open(Encoder delegate, Path file, String encoderId) {
        Objects.requireNonNull(delegate, "delegate");
        return open(() -> delegate, false, file, encoderId);
    }

    /**
     * Opens the cache stored in a file, creating the file if it does not exist, and opens the encoder only when a
     * vector is missing from the file.
     *
     * <p>The dimension and the similarity function are read from the file, so a run that finds every vector in it never
     * opens the encoder. A new file is written for the dimension and the similarity function of the encoder, which is
     * therefore opened at once. The encoder, once opened, is checked against the file as in {@link #open(Encoder, Path,
     * String)}, and is closed with this cache if it is {@link AutoCloseable}.
     *
     * @param opener opens the encoder that computes the vectors that are not in the file; called at most once
     * @param file the cache file; its parent directories are created
     * @param encoderId identifies the model of the encoder, for example its name; vectors of another identifier are
     *     never mixed with these
     * @return the open cache, to close when done
     * @throws IllegalArgumentException if the file is not a cache, or was written for another encoder identifier
     * @throws UncheckedIOException if the file cannot be read or written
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
