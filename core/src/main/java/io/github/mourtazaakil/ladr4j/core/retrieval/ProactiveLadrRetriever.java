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
 * Retrieves documents with proactive LADR: BM25 finds seed documents, then the seeds and all their neighbors in the
 * graph are scored against the query vector, in one pass.
 *
 * <p>The number of documents scored is at most {@code seedCount * (1 + graphDegree)}, whatever the size of the corpus:
 * latency is low and predictable. Scores are vector similarities.
 *
 * @see AdaptiveLadrRetriever
 */
public final class ProactiveLadrRetriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "ladr-proactive";

    private static final int[] NO_SEEDS = new int[0];

    private final Corpus corpus;
    private final CorpusStore store;
    private final Config config;

    private ProactiveLadrRetriever(Corpus corpus, Config config) {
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
    public static ProactiveLadrRetriever of(Corpus corpus) {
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
    public static ProactiveLadrRetriever of(Corpus corpus, Config config) {
        Objects.requireNonNull(corpus, "corpus");
        Objects.requireNonNull(config, "config");
        Retrievals.requireVectorIndex(corpus, VectorIndex.NEIGHBOR_GRAPH, ProactiveLadrRetriever.class.getSimpleName());
        return new ProactiveLadrRetriever(corpus, config);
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
        return store.read(snapshot -> {
            var exploration = new GraphExploration(snapshot, queryVector, filter, request.limit(), hnsw);
            int budget = config.seedCount() * snapshot.graph().degree();
            int[] seeds = NO_SEEDS;
            if (!exploration.visitAllAcceptedWithin(budget)) {
                seeds = exploration.visitSeeds(lexicalQuery, config.seedCount());
                for (int seed : seeds) {
                    exploration.visitNeighbors(seed);
                }
            }
            TopScores.Ranking ranking = exploration.best().drain();
            long searched = System.nanoTime();
            return new Response(
                    Retrievals.hitsOfOrdinals(snapshot, ranking, request.limit()),
                    new Response.Statistics(
                            seeds.length,
                            exploration.scored(),
                            seeds.length == 0 ? 0 : 1,
                            Retrievals.since(start),
                            Retrievals.between(start, searched)));
        });
    }

    /**
     * The configuration of a {@link ProactiveLadrRetriever}.
     *
     * @param seedCount the number of BM25 results used as seeds; higher improves recall and costs time
     */
    public record Config(int seedCount) {

        /** Default {@link #seedCount()}. */
        public static final int DEFAULT_SEED_COUNT = 100;

        /**
         * Creates a configuration.
         *
         * @throws IllegalArgumentException if {@code seedCount} is not strictly positive
         */
        public Config {
            Arguments.requirePositive(seedCount, "seedCount");
        }

        /**
         * Returns the default configuration: {@value #DEFAULT_SEED_COUNT} seeds.
         *
         * @return the configuration
         */
        public static Config defaults() {
            return new Config(DEFAULT_SEED_COUNT);
        }

        /**
         * Returns a copy with another number of seeds.
         *
         * @param newSeedCount the number of BM25 results used as seeds
         * @return the new configuration
         */
        public Config withSeedCount(int newSeedCount) {
            return new Config(newSeedCount);
        }
    }
}
