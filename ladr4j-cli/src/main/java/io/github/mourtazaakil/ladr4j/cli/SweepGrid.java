/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.core.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.HnswDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.github.mourtazaakil.ladr4j.core.RrfHybridRetriever;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The parameter grid of {@code bench --sweep}: each method is run over its own knobs, so that methods are compared as
 * quality/latency curves instead of one hand-picked point each.
 *
 * <p>BM25 and exact dense search have no knob and appear once.
 */
final class SweepGrid {

    static final List<Integer> HNSW_CANDIDATE_COUNTS = List.of(10, 20, 50, 100, 200, 500);
    static final List<Integer> RRF_CANDIDATE_COUNTS = List.of(50, 100, 200, 500);
    static final List<Integer> PROACTIVE_SEED_COUNTS = List.of(10, 20, 50, 100, 200);
    static final List<Integer> ADAPTIVE_SEED_COUNTS = List.of(10, 20, 50, 100);
    static final List<Integer> ADAPTIVE_EXPANSION_WIDTHS = List.of(8, 16, 32);

    private static final String CANDIDATES_LABEL = "%s (candidates=%d)";
    private static final String SEEDS_LABEL = "%s (seeds=%d)";

    private SweepGrid() {}

    /**
     * Creates the retrievers of the grid, in report order.
     *
     * <p>The HNSW and RRF retrievers fetch {@code max(limit, candidateCount)} candidates, so a candidate count below
     * the request limit behaves exactly like the limit. Such values are merged into one point at the limit instead of
     * being measured several times under different labels.
     *
     * @param corpora the corpus each method runs on, see {@link BenchCorpus#of(RetrieverStrategy)}
     * @param limit the number of hits requested per query
     * @return the retrievers, by label
     */
    static Map<String, Retriever> retrievers(Map<BenchCorpus, Corpus> corpora, int limit) {
        Corpus graphCorpus = BenchCorpus.of(RetrieverStrategy.ADAPTIVE_LADR).in(corpora);
        Corpus hnswCorpus = BenchCorpus.of(RetrieverStrategy.HNSW_DENSE).in(corpora);
        Map<String, Retriever> retrievers = new LinkedHashMap<>();
        retrievers.put(RetrieverStrategy.BM25.label(), RetrieverStrategy.BM25.create(graphCorpus));
        retrievers.put(RetrieverStrategy.EXACT_DENSE.label(), RetrieverStrategy.EXACT_DENSE.create(graphCorpus));
        for (int count : effective(HNSW_CANDIDATE_COUNTS, limit)) {
            retrievers.put(
                    label(CANDIDATES_LABEL, RetrieverStrategy.HNSW_DENSE, count),
                    HnswDenseRetriever.of(
                            hnswCorpus, HnswDenseRetriever.Config.defaults().withCandidateCount(count)));
        }
        for (int count : effective(RRF_CANDIDATE_COUNTS, limit)) {
            retrievers.put(
                    label(CANDIDATES_LABEL, RetrieverStrategy.RRF_HYBRID, count),
                    RrfHybridRetriever.of(
                            hnswCorpus, RrfHybridRetriever.Config.defaults().withCandidateCount(count)));
        }
        for (int seeds : PROACTIVE_SEED_COUNTS) {
            retrievers.put(
                    label(SEEDS_LABEL, RetrieverStrategy.PROACTIVE_LADR, seeds),
                    ProactiveLadrRetriever.of(
                            graphCorpus,
                            ProactiveLadrRetriever.Config.defaults().withSeedCount(seeds)));
        }
        for (int seeds : ADAPTIVE_SEED_COUNTS) {
            for (int width : ADAPTIVE_EXPANSION_WIDTHS) {
                retrievers.put(
                        String.format(
                                Locale.ROOT,
                                "%s (seeds=%d, width=%d)",
                                RetrieverStrategy.ADAPTIVE_LADR.label(),
                                seeds,
                                width),
                        AdaptiveLadrRetriever.of(
                                graphCorpus,
                                AdaptiveLadrRetriever.Config.defaults()
                                        .withSeedCount(seeds)
                                        .withExpansionWidth(width)));
            }
        }
        return retrievers;
    }

    /** The distinct values of a grid, each raised to the limit when below it, in ascending order. */
    static List<Integer> effective(List<Integer> values, int limit) {
        return values.stream().map(value -> Math.max(value, limit)).distinct().toList();
    }

    private static String label(String pattern, RetrieverStrategy strategy, int value) {
        return String.format(Locale.ROOT, pattern, strategy.label(), value);
    }
}
