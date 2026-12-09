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
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TopDocs;

/**
 * Retrieves documents with BM25 and with HNSW, and fuses the two rankings with Reciprocal Rank Fusion.
 *
 * <p>A document's fused score is the sum, over the rankings that contain it, of {@code 1 / (rankConstant + rank)}. The
 * common "hybrid search": robust, but it can only reorder what each search found on its own. Scores are fused scores.
 */
public final class RrfHybridRetriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "hybrid-rrf";

    private final Corpus corpus;
    private final CorpusStore store;
    private final Config config;

    private RrfHybridRetriever(Corpus corpus, Config config) {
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
    public static RrfHybridRetriever of(Corpus corpus) {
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
    public static RrfHybridRetriever of(Corpus corpus, Config config) {
        Objects.requireNonNull(corpus, "corpus");
        Objects.requireNonNull(config, "config");
        Retrievals.requireVectorIndex(corpus, VectorIndex.HNSW, RrfHybridRetriever.class.getSimpleName());
        return new RrfHybridRetriever(corpus, config);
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
        int count = Math.max(request.limit(), config.candidateCount());
        return store.read(snapshot -> {
            TopDocs lexical = Retrievals.bm25(snapshot, lexicalQuery, filter, count);
            TopDocs dense = Retrievals.hnsw(snapshot, queryVector, filter, count);
            TopDocs fused = TopDocs.rrf(request.limit(), config.rankConstant(), new TopDocs[] {lexical, dense});
            // BM25 compares no vector: the vectors compared are those of the HNSW search.
            int scored = Math.toIntExact(dense.totalHits.value());
            long searched = System.nanoTime();
            return new Response(
                    Retrievals.hits(snapshot, fused.scoreDocs, request.limit()),
                    new Response.Statistics(
                            0, scored, 0, Retrievals.since(start), Retrievals.between(start, searched)));
        });
    }

    /**
     * The configuration of an {@link RrfHybridRetriever}.
     *
     * @param candidateCount the number of documents each search contributes to the fusion; never less than the request
     *     limit
     * @param rankConstant the constant added to each rank; higher values flatten the difference between ranks
     */
    public record Config(int candidateCount, int rankConstant) {

        /** Default {@link #candidateCount()}. */
        public static final int DEFAULT_CANDIDATE_COUNT = 100;

        /** Default {@link #rankConstant()}, the value proposed by the authors of Reciprocal Rank Fusion. */
        public static final int DEFAULT_RANK_CONSTANT = 60;

        /**
         * Creates a configuration.
         *
         * @throws IllegalArgumentException if a value is not strictly positive
         */
        public Config {
            Arguments.requirePositive(candidateCount, "candidateCount");
            Arguments.requirePositive(rankConstant, "rankConstant");
        }

        /**
         * Returns the default configuration: {@value #DEFAULT_CANDIDATE_COUNT} candidates per search and a rank constant
         * of {@value #DEFAULT_RANK_CONSTANT}.
         *
         * @return the configuration
         */
        public static Config defaults() {
            return new Config(DEFAULT_CANDIDATE_COUNT, DEFAULT_RANK_CONSTANT);
        }

        /**
         * Returns a copy with another number of candidates.
         *
         * @param newCandidateCount the number of documents each search contributes
         * @return the new configuration
         */
        public Config withCandidateCount(int newCandidateCount) {
            return new Config(newCandidateCount, rankConstant);
        }

        /**
         * Returns a copy with another rank constant.
         *
         * @param newRankConstant the constant added to each rank
         * @return the new configuration
         */
        public Config withRankConstant(int newRankConstant) {
            return new Config(candidateCount, newRankConstant);
        }
    }
}
