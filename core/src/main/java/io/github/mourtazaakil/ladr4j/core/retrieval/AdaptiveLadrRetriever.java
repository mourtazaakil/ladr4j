/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusStore;
import io.github.mourtazaakil.ladr4j.core.internal.retrieval.GraphExploration;
import io.github.mourtazaakil.ladr4j.core.internal.retrieval.Retrievals;
import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.util.Objects;
import org.apache.lucene.search.Query;

/**
 * Retrieves documents with adaptive LADR: BM25 finds seed documents, which are scored against the query vector; then
 * the neighbors of the {@link Config#expansionWidth()} best documents found so far are scored, round after round, until
 * every one of these documents has been expanded.
 *
 * <p>The exploration follows the query: it goes further where relevant documents cluster, and stops early where they
 * do not. It is bounded by {@link Config#maxIterations()}. Higher quality than {@link ProactiveLadrRetriever} for the
 * same number of seeds, with a latency that varies with the query. Scores are vector similarities.
 */
public final class AdaptiveLadrRetriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "ladr-adaptive";

    private static final int[] NO_SEEDS = new int[0];

    private final Corpus corpus;
    private final CorpusStore store;
    private final Config config;

    private AdaptiveLadrRetriever(Corpus corpus, Config config) {
        this.corpus = corpus;
        this.store = CorpusAccess.store(corpus);
        this.config = config;
    }

    /**
     * Creates a retriever with the default configuration.
     *
     * @param corpus the corpus to search
     * @return the retriever
     * @throws IllegalArgumentException if the corpus does not maintain {@link VectorIndex#NEIGHBOR_GRAPH}
     */
    public static AdaptiveLadrRetriever of(Corpus corpus) {
        return of(corpus, Config.defaults());
    }

    /**
     * Creates a retriever.
     *
     * @param corpus the corpus to search
     * @param config the configuration
     * @return the retriever
     * @throws IllegalArgumentException if the corpus does not maintain {@link VectorIndex#NEIGHBOR_GRAPH}
     */
    public static AdaptiveLadrRetriever of(Corpus corpus, Config config) {
        Objects.requireNonNull(corpus, "corpus");
        Objects.requireNonNull(config, "config");
        Retrievals.requireVectorIndex(corpus, VectorIndex.NEIGHBOR_GRAPH, AdaptiveLadrRetriever.class.getSimpleName());
        return new AdaptiveLadrRetriever(corpus, config);
    }

    @Override
    public Response retrieve(Request request) {
        Objects.requireNonNull(request, "request");
        return store.telemetry().retrieve(NAME, request, () -> search(request));
    }

    private Response search(Request request) {
        long start = System.nanoTime();
        Query lexicalQuery = Retrievals.lexicalQuery(corpus, request.query());
        float[] queryVector = corpus.config().encoder().encodeQuery(request.query());
        Query filter = Retrievals.filterQuery(request);
        boolean hnsw = corpus.config().vectorIndexes().contains(VectorIndex.HNSW);
        int capacity = Math.max(request.limit(), config.expansionWidth());
        return store.read(snapshot -> {
            var exploration = new GraphExploration(snapshot, queryVector, filter, capacity, hnsw);
            int budget = config.seedCount() * snapshot.graph().degree();
            int[] seeds = NO_SEEDS;
            int iterations = 0;
            if (!exploration.visitAllAcceptedWithin(budget)) {
                seeds = exploration.visitSeeds(lexicalQuery, config.seedCount());
                iterations = exploration.expand(config.expansionWidth(), config.maxIterations());
            }
            TopScores.Ranking ranking = exploration.best().drain();
            long searched = System.nanoTime();
            return new Response(
                    Retrievals.hitsOfOrdinals(snapshot, ranking, request.limit()),
                    new Response.Statistics(
                            seeds.length,
                            exploration.scored(),
                            iterations,
                            Retrievals.since(start),
                            Retrievals.between(start, searched)));
        });
    }

    /**
     * The configuration of an {@link AdaptiveLadrRetriever}.
     *
     * @param seedCount the number of BM25 results used as seeds
     * @param expansionWidth the number of best documents whose neighbors are explored, whatever the request limit;
     *     exploration stops when these documents have all been expanded
     * @param maxIterations the maximum number of exploration rounds, which bounds the latency of difficult queries
     */
    public record Config(int seedCount, int expansionWidth, int maxIterations) {

        /** Default {@link #seedCount()}. */
        public static final int DEFAULT_SEED_COUNT = 100;

        /** Default {@link #expansionWidth()}. */
        public static final int DEFAULT_EXPANSION_WIDTH = 32;

        /** Default {@link #maxIterations()}. */
        public static final int DEFAULT_MAX_ITERATIONS = 16;

        /**
         * Creates a configuration.
         *
         * @throws IllegalArgumentException if a value is not strictly positive
         */
        public Config {
            Arguments.requirePositive(seedCount, "seedCount");
            Arguments.requirePositive(expansionWidth, "expansionWidth");
            Arguments.requirePositive(maxIterations, "maxIterations");
        }

        /**
         * Returns the default configuration: {@value #DEFAULT_SEED_COUNT} seeds, an expansion width of
         * {@value #DEFAULT_EXPANSION_WIDTH} and at most {@value #DEFAULT_MAX_ITERATIONS} rounds.
         *
         * @return the configuration
         */
        public static Config defaults() {
            return new Config(DEFAULT_SEED_COUNT, DEFAULT_EXPANSION_WIDTH, DEFAULT_MAX_ITERATIONS);
        }

        /**
         * Returns a copy with another number of seeds.
         *
         * @param newSeedCount the number of BM25 results used as seeds
         * @return the new configuration
         */
        public Config withSeedCount(int newSeedCount) {
            return new Config(newSeedCount, expansionWidth, maxIterations);
        }

        /**
         * Returns a copy with another expansion width.
         *
         * @param newExpansionWidth the number of best documents whose neighbors are explored
         * @return the new configuration
         */
        public Config withExpansionWidth(int newExpansionWidth) {
            return new Config(seedCount, newExpansionWidth, maxIterations);
        }

        /**
         * Returns a copy with another maximum number of rounds.
         *
         * @param newMaxIterations the maximum number of exploration rounds
         * @return the new configuration
         */
        public Config withMaxIterations(int newMaxIterations) {
            return new Config(seedCount, expansionWidth, newMaxIterations);
        }
    }
}
