/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusStore;
import io.github.mourtazaakil.ladr4j.core.internal.retrieval.Retrievals;
import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import java.util.Objects;
import org.apache.lucene.search.TopDocs;

/**
 * Retrieves documents with an approximate nearest-neighbor search in Lucene's HNSW index.
 *
 * <p>The usual way to serve dense retrieval: sub-linear cost, with a recall that grows with
 * {@link Config#candidateCount()}. Scores are vector similarities.
 */
public final class HnswDenseRetriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "dense-hnsw";

    private final Corpus corpus;
    private final CorpusStore store;
    private final Config config;

    private HnswDenseRetriever(Corpus corpus, Config config) {
        this.corpus = corpus;
        this.store = CorpusAccess.store(corpus);
        this.config = config;
    }

    /**
     * Creates a retriever with the default configuration.
     *
     * @param corpus the corpus to search
     * @return the retriever
     * @throws IllegalArgumentException if the corpus does not maintain {@link VectorIndex#HNSW}
     */
    public static HnswDenseRetriever of(Corpus corpus) {
        return of(corpus, Config.defaults());
    }

    /**
     * Creates a retriever.
     *
     * @param corpus the corpus to search
     * @param config the configuration
     * @return the retriever
     * @throws IllegalArgumentException if the corpus does not maintain {@link VectorIndex#HNSW}
     */
    public static HnswDenseRetriever of(Corpus corpus, Config config) {
        Objects.requireNonNull(corpus, "corpus");
        Objects.requireNonNull(config, "config");
        Retrievals.requireVectorIndex(corpus, VectorIndex.HNSW, HnswDenseRetriever.class.getSimpleName());
        return new HnswDenseRetriever(corpus, config);
    }

    @Override
    public Response retrieve(Request request) {
        Objects.requireNonNull(request, "request");
        return store.telemetry().retrieve(NAME, request, () -> search(request));
    }

    private Response search(Request request) {
        long start = System.nanoTime();
        float[] queryVector = corpus.config().encoder().encodeQuery(request.query());
        int count = Math.max(request.limit(), config.candidateCount());
        return store.read(snapshot -> {
            TopDocs top = Retrievals.hnsw(snapshot, queryVector, Retrievals.filterQuery(request), count);
            // Retrievals.hnsw reports the number of vectors compared to the query vector as the total hit count.
            int scored = Math.toIntExact(top.totalHits.value());
            long searched = System.nanoTime();
            return new Response(
                    Retrievals.hits(snapshot, top.scoreDocs, request.limit()),
                    new Response.Statistics(
                            0, scored, 0, Retrievals.since(start), Retrievals.between(start, searched)));
        });
    }

    /**
     * The configuration of an {@link HnswDenseRetriever}.
     *
     * @param candidateCount the number of candidates the HNSW search keeps while exploring the graph (often called
     *     {@code ef}); higher improves recall and costs time; never less than the request limit
     */
    public record Config(int candidateCount) {

        /** Default {@link #candidateCount()}. */
        public static final int DEFAULT_CANDIDATE_COUNT = 100;

        /**
         * Creates a configuration.
         *
         * @throws IllegalArgumentException if {@code candidateCount} is not strictly positive
         */
        public Config {
            Arguments.requirePositive(candidateCount, "candidateCount");
        }

        /**
         * Returns the default configuration: {@value #DEFAULT_CANDIDATE_COUNT} candidates.
         *
         * @return the configuration
         */
        public static Config defaults() {
            return new Config(DEFAULT_CANDIDATE_COUNT);
        }

        /**
         * Returns a copy with another number of candidates.
         *
         * @param newCandidateCount the number of candidates
         * @return the new configuration
         */
        public Config withCandidateCount(int newCandidateCount) {
            return new Config(newCandidateCount);
        }
    }
}
