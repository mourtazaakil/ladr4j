/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.HnswDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.RrfHybridRetriever;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The retrievers {@code bench} compares: each method with its defaults, or with {@code --sweep} over its own knobs, so
 * that methods are compared as quality/latency curves instead of one hand-picked point each. BM25 and exact dense
 * search have no knob and appear once.
 */
final class BenchRetrievers {

    static final List<Integer> HNSW_CANDIDATE_COUNTS = List.of(10, 20, 50, 100, 200, 500);
    static final List<Integer> RRF_CANDIDATE_COUNTS = List.of(50, 100, 200, 500);
    static final List<Integer> PROACTIVE_SEED_COUNTS = List.of(10, 20, 50, 100, 200);
    static final List<Integer> ADAPTIVE_SEED_COUNTS = List.of(10, 20, 50, 100);
    static final List<Integer> ADAPTIVE_EXPANSION_WIDTHS = List.of(8, 16, 32);

    private static final String CANDIDATES_LABEL = "%s (candidates=%d)";
    private static final String SEEDS_LABEL = "%s (seeds=%d)";
    private static final String ADAPTIVE_LABEL = "%s (seeds=%d, width=%d)";

    private BenchRetrievers() {}

    /** Creates the retrievers of the given strategies with their default parameters, each over the corpus it needs. */
    static Map<String, Retriever> defaults(Map<BenchCorpus, Corpus> corpora, Set<RetrieverStrategy> methods) {
        Map<String, Retriever> retrievers = new LinkedHashMap<>();
        for (RetrieverStrategy strategy : methods) {
            retrievers.put(
                    strategy.label(), strategy.create(BenchCorpus.of(strategy).in(corpora)));
        }
        return retrievers;
    }

    /**
     * Creates the retrievers of the sweep grid, in report order.
     *
     * <p>The HNSW and RRF retrievers fetch {@code max(limit, candidateCount)} candidates, so a candidate count below
     * the request limit behaves exactly like the limit. Such values are merged into one point at the limit instead of
     * being measured several times under different labels.
     *
     * @param corpora the corpus each method runs on, see {@link BenchCorpus#of(RetrieverStrategy)}; it need only hold
     *     the corpora of the chosen methods
     * @param limit the number of hits requested per query
     * @param methods the methods to run; the grid of any other method is left out
     * @return the retrievers, by label
     */
    static Map<String, Retriever> sweep(Map<BenchCorpus, Corpus> corpora, int limit, Set<RetrieverStrategy> methods) {
        Set<RetrieverStrategy> withoutKnob = EnumSet.of(RetrieverStrategy.BM25, RetrieverStrategy.EXACT_DENSE);
        withoutKnob.retainAll(methods);
        Map<String, Retriever> retrievers = defaults(corpora, withoutKnob);
        corpusOf(RetrieverStrategy.HNSW_DENSE, corpora, methods)
                .ifPresent(corpus -> addHnsw(retrievers, corpus, limit));
        corpusOf(RetrieverStrategy.RRF_HYBRID, corpora, methods).ifPresent(corpus -> addRrf(retrievers, corpus, limit));
        corpusOf(RetrieverStrategy.PROACTIVE_LADR, corpora, methods)
                .ifPresent(corpus -> addProactive(retrievers, corpus));
        corpusOf(RetrieverStrategy.ADAPTIVE_LADR, corpora, methods)
                .ifPresent(corpus -> addAdaptive(retrievers, corpus));
        return retrievers;
    }

    /** The corpus a strategy runs on, when it is among the methods. */
    private static Optional<Corpus> corpusOf(
            RetrieverStrategy strategy, Map<BenchCorpus, Corpus> corpora, Set<RetrieverStrategy> methods) {
        return methods.contains(strategy) ? Optional.of(BenchCorpus.of(strategy).in(corpora)) : Optional.empty();
    }

    private static void addHnsw(Map<String, Retriever> retrievers, Corpus hnswCorpus, int limit) {
        for (int count : effective(HNSW_CANDIDATE_COUNTS, limit)) {
            retrievers.put(
                    label(CANDIDATES_LABEL, RetrieverStrategy.HNSW_DENSE, count),
                    HnswDenseRetriever.of(
                            hnswCorpus, HnswDenseRetriever.Config.defaults().withCandidateCount(count)));
        }
    }

    private static void addRrf(Map<String, Retriever> retrievers, Corpus hnswCorpus, int limit) {
        for (int count : effective(RRF_CANDIDATE_COUNTS, limit)) {
            retrievers.put(
                    label(CANDIDATES_LABEL, RetrieverStrategy.RRF_HYBRID, count),
                    RrfHybridRetriever.of(
                            hnswCorpus, RrfHybridRetriever.Config.defaults().withCandidateCount(count)));
        }
    }

    private static void addProactive(Map<String, Retriever> retrievers, Corpus graphCorpus) {
        for (int seeds : PROACTIVE_SEED_COUNTS) {
            retrievers.put(
                    label(SEEDS_LABEL, RetrieverStrategy.PROACTIVE_LADR, seeds),
                    ProactiveLadrRetriever.of(
                            graphCorpus,
                            ProactiveLadrRetriever.Config.defaults().withSeedCount(seeds)));
        }
    }

    private static void addAdaptive(Map<String, Retriever> retrievers, Corpus graphCorpus) {
        for (int seeds : ADAPTIVE_SEED_COUNTS) {
            for (int width : ADAPTIVE_EXPANSION_WIDTHS) {
                retrievers.put(
                        label(ADAPTIVE_LABEL, RetrieverStrategy.ADAPTIVE_LADR, seeds, width),
                        AdaptiveLadrRetriever.of(
                                graphCorpus,
                                AdaptiveLadrRetriever.Config.defaults()
                                        .withSeedCount(seeds)
                                        .withExpansionWidth(width)));
            }
        }
    }

    /** The distinct values of a grid, each raised to the limit when below it, in ascending order. */
    static List<Integer> effective(List<Integer> values, int limit) {
        return values.stream().map(value -> Math.max(value, limit)).distinct().toList();
    }

    private static String label(String pattern, RetrieverStrategy strategy, Object... values) {
        Object[] arguments = Stream.concat(Stream.of(strategy.label()), Arrays.stream(values))
                .toArray();
        return String.format(Locale.ROOT, pattern, arguments);
    }
}
