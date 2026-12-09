/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.corpus;

/**
 * A structure over the document vectors that a corpus may maintain. The vectors themselves are always stored, and
 * {@link io.github.mourtazaakil.ladr4j.core.retrieval.ExactDenseRetriever} and {@link io.github.mourtazaakil.ladr4j.core.retrieval.Bm25Retriever} need no index; each structure listed here costs indexing
 * time, memory or disk space, and serves the retrievers named below.
 */
public enum VectorIndex {

    /**
     * The LADR neighbor graph: the nearest neighbors of every document, kept up to date as documents are added. It
     * is needed by {@link io.github.mourtazaakil.ladr4j.core.retrieval.ProactiveLadrRetriever} and {@link io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever}.
     */
    NEIGHBOR_GRAPH,

    /**
     * Lucene's HNSW index, a navigable graph built by Lucene for approximate nearest-neighbor search. It is needed
     * by {@link io.github.mourtazaakil.ladr4j.core.retrieval.HnswDenseRetriever} and {@link io.github.mourtazaakil.ladr4j.core.retrieval.RrfHybridRetriever}, and it is the most expensive part of building
     * and merging an index.
     */
    HNSW
}
