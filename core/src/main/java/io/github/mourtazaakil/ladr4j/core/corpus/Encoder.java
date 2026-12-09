/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.corpus;

import java.util.List;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * Turns text into dense vectors.
 *
 * <p>Queries and passages are encoded by separate methods because many embedding models treat them differently (for
 * example with a {@code "query: "} or {@code "passage: "} prefix). Every vector has {@link #dimension()} components and
 * is compared with {@link #similarity()}.
 *
 * <p>Implementations must be thread-safe: retrievers encode queries concurrently. An encoder is owned by the
 * application, which closes it if it holds resources; a corpus never closes its encoder.
 */
public interface Encoder {

    /**
     * Returns the number of components of every vector this encoder produces.
     *
     * @return the dimension, strictly positive
     */
    int dimension();

    /**
     * Returns the function that compares the vectors this encoder produces.
     *
     * <p>Encoders that produce unit-length vectors should return {@link VectorSimilarityFunction#DOT_PRODUCT}, which is
     * equivalent to cosine similarity on such vectors and faster to compute.
     *
     * @return the similarity function
     */
    VectorSimilarityFunction similarity();

    /**
     * Encodes a search query.
     *
     * @param query the text of the query, not blank
     * @return the vector of the query, with {@link #dimension()} components
     */
    float[] encodeQuery(String query);

    /**
     * Encodes passages to index, in one batch.
     *
     * @param passages the texts to encode, none blank
     * @return one vector per passage, in the same order, each with {@link #dimension()} components
     */
    List<float[]> encodePassages(List<String> passages);
}
