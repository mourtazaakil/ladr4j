/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Computes the vectors a {@link VectorFile} lacks with a delegate encoder opened on first use, and appends them. */
final class MissComputer {

    private final VectorFile vectors;
    private final Supplier<? extends Encoder> opener;
    private final boolean ownsDelegate;
    // Read and written only with appendLock held, as the delegate is needed only to compute what the file lacks.
    private @Nullable Encoder delegate;
    private boolean closed;
    private final Lock appendLock = new ReentrantLock();
    private final AtomicLong computedVectors = new AtomicLong();
    private final AtomicLong computingNanos = new AtomicLong();

    MissComputer(
            VectorFile vectors, Supplier<? extends Encoder> opener, boolean ownsDelegate, @Nullable Encoder delegate) {
        this.vectors = vectors;
        this.opener = opener;
        this.ownsDelegate = ownsDelegate;
        this.delegate = delegate;
    }

    long computedVectors() {
        return computedVectors.get();
    }

    Duration computingTime() {
        return Duration.ofNanos(computingNanos.get());
    }

    // Serialized: a thread that waits finds, once it holds the lock, what the previous one has appended.
    void fill(
            List<String> texts,
            CacheKey[] keys,
            float[][] found,
            BiFunction<Encoder, List<String>, List<float[]>> computer) {
        appendLock.lock();
        try {
            Map<CacheKey, String> misses = new LinkedHashMap<>();
            for (int i = 0; i < found.length; i++) {
                if (found[i] == null) {
                    int entry = vectors.find(keys[i]);
                    if (entry >= 0) {
                        found[i] = vectors.read(entry);
                    } else {
                        misses.putIfAbsent(keys[i], texts.get(i));
                    }
                }
            }
            if (misses.isEmpty()) {
                return;
            }
            List<float[]> computed = compute(new ArrayList<>(misses.values()), computer);
            Map<CacheKey, float[]> byKey = new LinkedHashMap<>();
            int next = 0;
            for (CacheKey key : misses.keySet()) {
                byKey.put(key, computed.get(next++));
            }
            vectors.append(byKey);
            for (int i = 0; i < found.length; i++) {
                if (found[i] == null) {
                    found[i] = Objects.requireNonNull(byKey.get(keys[i])).clone();
                }
            }
        } finally {
            appendLock.unlock();
        }
    }

    private List<float[]> compute(List<String> missing, BiFunction<Encoder, List<String>, List<float[]>> computer) {
        long start = System.nanoTime();
        List<float[]> computed = computer.apply(delegate(), missing);
        computingNanos.addAndGet(System.nanoTime() - start);
        if (computed.size() != missing.size()) {
            throw new IllegalStateException(
                    "the encoder returned " + computed.size() + " vectors for " + missing.size() + " texts");
        }
        for (float[] vector : computed) {
            if (vector.length != vectors.dimension()) {
                throw new IllegalStateException("the encoder returned a vector of " + vector.length
                        + " components, expected " + vectors.dimension());
            }
        }
        computedVectors.addAndGet(missing.size());
        return computed;
    }

    // Opens the encoder the first time it is needed; the caller holds appendLock.
    private Encoder delegate() {
        Encoder open = delegate;
        if (open == null) {
            open = opener.get();
            try {
                vectors.requireMatch(open);
            } catch (IllegalArgumentException e) {
                // A model that does not match is never used again, so nothing else would release its memory.
                closeAfterFailure(open, e);
                throw e;
            }
            delegate = open;
        }
        return open;
    }

    /** Closes an encoder that a failure leaves unused, adding to the failure what its own closing throws. */
    static void closeAfterFailure(Encoder encoder, Exception failure) {
        if (encoder instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception suppressed) {
                failure.addSuppressed(suppressed);
            }
        }
    }

    /**
     * Closes the vector file and, if it owns it, the delegate; does nothing once closed.
     *
     * @throws UncheckedIOException if the file cannot be closed
     * @throws IllegalStateException if the delegate cannot be closed; the first of both failures is thrown, the other
     *     added to it as suppressed
     */
    void close() {
        appendLock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            @Nullable RuntimeException failure = null;
            try {
                vectors.close();
            } catch (IOException e) {
                failure = new UncheckedIOException("cannot close the vector cache", e);
            }
            try {
                closeDelegate();
            } catch (IllegalStateException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
            if (failure != null) {
                throw failure;
            }
        } finally {
            appendLock.unlock();
        }
    }

    private void closeDelegate() {
        if (ownsDelegate && delegate instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                throw new IllegalStateException("cannot close the encoder of the vector cache", e);
            }
        }
    }
}
