/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.SparseFixedBitSet;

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
    private final Config config;

    private AdaptiveLadrRetriever(Corpus corpus, Config config) {
        this.corpus = corpus;
        this.config = config;
    }

    /**
     * Creates a retriever with the default configuration.
     *
     * @param corpus the corpus to search
     * @return the retriever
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
     */
    public static AdaptiveLadrRetriever of(Corpus corpus, Config config) {
        return new AdaptiveLadrRetriever(
                Objects.requireNonNull(corpus, "corpus"), Objects.requireNonNull(config, "config"));
    }

    @Override
    public Response retrieve(Request request) {
        Objects.requireNonNull(request, "request");
        return corpus.telemetry().retrieve(NAME, request, () -> search(request));
    }

    private Response search(Request request) {
        long start = System.nanoTime();
        Query lexicalQuery = Retrievals.lexicalQuery(corpus, request.query());
        float[] queryVector = corpus.config().encoder().encodeQuery(request.query());
        Query filter = Retrievals.filterQuery(request);
        int capacity = Math.max(request.limit(), config.expansionWidth());
        return corpus.read(snapshot -> {
            var exploration = new GraphExploration(snapshot, queryVector, filter, capacity);
            int budget = config.seedCount() * snapshot.graph().degree();
            int[] seeds = NO_SEEDS;
            int iterations = 0;
            if (!exploration.visitAllAcceptedWithin(budget)) {
                seeds = exploration.visitSeeds(lexicalQuery, config.seedCount());
                iterations = expand(exploration, snapshot.ordinalCount());
            }
            return new Response(
                    Retrievals.hitsOfOrdinals(snapshot, exploration.best().drain(), request.limit()),
                    new Response.Statistics(seeds.length, exploration.scored(), iterations, Retrievals.since(start)));
        });
    }

    // Expands the best documents round after round, until they have all been expanded; returns the number of rounds.
    private int expand(GraphExploration exploration, int ordinalCount) throws IOException {
        var expanded = new SparseFixedBitSet(Math.max(1, ordinalCount));
        int iterations = 0;
        int[] frontier = unexpanded(exploration.best().top(config.expansionWidth()), expanded);
        while (frontier.length > 0 && iterations < config.maxIterations()) {
            for (int ordinal : frontier) {
                exploration.visitNeighbors(ordinal);
            }
            iterations++;
            frontier = unexpanded(exploration.best().top(config.expansionWidth()), expanded);
        }
        return iterations;
    }

    // Returns the best documents that have not been expanded yet, and marks them expanded.
    private static int[] unexpanded(TopScores best, SparseFixedBitSet expanded) {
        int[] frontier = new int[best.size()];
        int count = 0;
        for (int index = 0; index < best.size(); index++) {
            int ordinal = best.idAt(index);
            if (!expanded.getAndSet(ordinal)) {
                frontier[count++] = ordinal;
            }
        }
        return Arrays.copyOf(frontier, count);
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
