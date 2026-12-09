/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * Serves query vectors from memory, so that answering a query never reads the file of a {@link CachedEncoder}.
 *
 * <p>A benchmark encodes its queries before measuring, but a dense retriever still asks its encoder for the vector of
 * every query it answers. Backed by a file, that is a read from storage inside the measured window: under a memory
 * limit it faults in pages that have nothing to do with the index, and it would be charged to the dense methods alone.
 * {@link #pin(Collection)} resolves the vectors once, before the measurement; after that, queries are answered from
 * memory.
 *
 * <p>A query that was not pinned, and the passages, are delegated unchanged. Instances are thread-safe. Closing one
 * releases the pinned vectors and leaves the delegate open: its owner closes it.
 */
public final class PinnedQueryEncoder implements Encoder, AutoCloseable {

    private final Encoder delegate;
    private final Map<String, float[]> pinned = new ConcurrentHashMap<>();

    /**
     * Creates an encoder that pins nothing yet.
     *
     * @param delegate the encoder that computes whatever is not pinned
     */
    public PinnedQueryEncoder(Encoder delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    /**
     * Resolves the vectors of queries through the delegate and keeps them in memory.
     *
     * @param queries the query texts
     */
    public void pin(Collection<String> queries) {
        Map<String, float[]> resolved = new HashMap<>();
        for (String query : queries) {
            resolved.computeIfAbsent(query, delegate::encodeQuery);
        }
        pinned.putAll(resolved);
    }

    @Override
    public int dimension() {
        return delegate.dimension();
    }

    @Override
    public VectorSimilarityFunction similarity() {
        return delegate.similarity();
    }

    /**
     * Returns the vector of a query, from memory if it was pinned.
     *
     * @param query the query text
     * @return a copy of the vector, which the caller may modify
     */
    @Override
    public float[] encodeQuery(String query) {
        float[] vector = pinned.get(Objects.requireNonNull(query, "query"));
        return vector == null ? delegate.encodeQuery(query) : vector.clone();
    }

    @Override
    public List<float[]> encodePassages(List<String> passages) {
        return delegate.encodePassages(passages);
    }

    /** Releases the pinned vectors; the delegate stays open. */
    @Override
    public void close() {
        pinned.clear();
    }
}
