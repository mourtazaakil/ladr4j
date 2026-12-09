/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ExactDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.HnswDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.RrfHybridRetriever;

/** The retrieval strategies a command can choose from, one for each retriever of {@code ladr4j-core}. */
public enum RetrieverStrategy {

    /** Lexical search with {@link Bm25Retriever}. */
    BM25("BM25"),

    /** Exhaustive dense search with {@link ExactDenseRetriever}. */
    EXACT_DENSE("Dense, exact"),

    /** Approximate dense search with {@link HnswDenseRetriever}. */
    HNSW_DENSE("Dense, HNSW"),

    /** BM25 and HNSW fused by Reciprocal Rank Fusion, with {@link RrfHybridRetriever}. */
    RRF_HYBRID("Hybrid, RRF"),

    /** One-pass LADR with {@link ProactiveLadrRetriever}. */
    PROACTIVE_LADR("LADR, proactive"),

    /** Iterative LADR with {@link AdaptiveLadrRetriever}. */
    ADAPTIVE_LADR("LADR, adaptive");

    private final String label;

    RetrieverStrategy(String label) {
        this.label = label;
    }

    /**
     * Returns the name under which reports list this strategy.
     *
     * @return the label
     */
    public String label() {
        return label;
    }

    /**
     * Creates the retriever of this strategy over a corpus.
     *
     * @param corpus the corpus to query
     * @return the retriever
     */
    public Retriever create(Corpus corpus) {
        return switch (this) {
            case BM25 -> Bm25Retriever.of(corpus);
            case EXACT_DENSE -> ExactDenseRetriever.of(corpus);
            case HNSW_DENSE -> HnswDenseRetriever.of(corpus);
            case RRF_HYBRID -> RrfHybridRetriever.of(corpus);
            case PROACTIVE_LADR -> ProactiveLadrRetriever.of(corpus);
            case ADAPTIVE_LADR -> AdaptiveLadrRetriever.of(corpus);
        };
    }
}
