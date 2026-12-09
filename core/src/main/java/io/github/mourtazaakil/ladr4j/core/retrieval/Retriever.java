/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;

/**
 * Finds the documents of a {@link Corpus} that are most relevant to a query.
 *
 * <p>Implementations differ in how they choose the documents they score, which sets their trade-off between quality and
 * cost:
 *
 * <ul>
 *   <li>{@link Bm25Retriever}: lexical matching only;
 *   <li>{@link ExactDenseRetriever}: every document, the quality ceiling of dense retrieval;
 *   <li>{@link HnswDenseRetriever}: an approximate nearest-neighbor search;
 *   <li>{@link RrfHybridRetriever}: BM25 and HNSW results, fused by rank;
 *   <li>{@link ProactiveLadrRetriever}: BM25 seeds and their neighbors, in one pass;
 *   <li>{@link AdaptiveLadrRetriever}: BM25 seeds, then the neighbors of the best documents until they stop changing.
 * </ul>
 *
 * <p>Implementations are thread-safe and see the changes made to the corpus up to the moment they start.
 */
public interface Retriever {

    /**
     * Answers a request.
     *
     * @param request the request
     * @return the response
     * @throws java.io.UncheckedIOException if the corpus cannot be read
     * @throws IllegalStateException if the corpus is closed
     */
    Response retrieve(Request request);
}
