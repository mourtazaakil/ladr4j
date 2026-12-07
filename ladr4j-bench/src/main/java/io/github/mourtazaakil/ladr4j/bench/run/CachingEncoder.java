/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import io.github.mourtazaakil.ladr4j.core.Encoder;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * Encodes each query once and returns the remembered vector afterwards; passages are encoded by the delegate every time.
 *
 * <p>Query encoding costs the same whatever the retriever, and on a CPU it often costs more than retrieval itself. A
 * benchmark that encodes every query before measuring compares the retrievers, not the model. Thread-safe if the
 * delegate is.
 */
public final class CachingEncoder implements Encoder {

    private final Encoder delegate;
    private final Map<String, float[]> queryVectors = new ConcurrentHashMap<>();

    private CachingEncoder(Encoder delegate) {
        this.delegate = delegate;
    }

    /**
     * Creates an encoder that remembers the query vectors of another one.
     *
     * @param delegate the encoder that computes the vectors
     * @return the caching encoder
     */
    public static CachingEncoder of(Encoder delegate) {
        return new CachingEncoder(Objects.requireNonNull(delegate, "delegate"));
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
     * Returns the vector of a query, encoded by the delegate on the first call only.
     *
     * @param query the query text
     * @return a copy of the remembered vector, which the caller may modify
     */
    @Override
    public float[] encodeQuery(String query) {
        return queryVectors.computeIfAbsent(query, delegate::encodeQuery).clone();
    }

    @Override
    public List<float[]> encodePassages(List<String> passages) {
        return delegate.encodePassages(passages);
    }
}
