/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai.autoconfigure;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.RrfHybridRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.Ladr4jDocumentRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.SpringAiEncoder;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code ladr4j.*} properties of the auto-configuration.
 *
 * <p>Every property but {@code ladr4j.corpus.path} defaults to the default of the ladr4j class it configures. Invalid
 * values fail the startup of the application.
 *
 * @param corpus the corpus
 * @param retriever the retriever
 */
@ConfigurationProperties(Ladr4jProperties.PREFIX)
public record Ladr4jProperties(
        @DefaultValue CorpusProperties corpus, @DefaultValue RetrieverProperties retriever) {

    /** The prefix of the properties. */
    public static final String PREFIX = "ladr4j";

    /** The name of the property that enables the auto-configuration, relative to {@link #PREFIX}. */
    public static final String CORPUS_PATH = "corpus.path";

    /** The retrieval strategies that {@link RetrieverProperties#strategy()} chooses from. */
    public enum Strategy {

        /** {@link io.github.mourtazaakil.ladr4j.core.retrieval.Bm25Retriever}: lexical matching only. */
        BM25,

        /** {@link io.github.mourtazaakil.ladr4j.core.retrieval.ExactDenseRetriever}: every document is scored. */
        EXACT_DENSE,

        /** {@link io.github.mourtazaakil.ladr4j.core.retrieval.HnswDenseRetriever}: approximate nearest-neighbor search. */
        HNSW_DENSE,

        /** {@link RrfHybridRetriever}: BM25 and HNSW results fused by rank. */
        RRF_HYBRID,

        /** {@link ProactiveLadrRetriever}: BM25 seeds and their neighbors, in one pass. */
        PROACTIVE_LADR,

        /** {@link AdaptiveLadrRetriever}: BM25 seeds, then the neighbors of the best documents until they stop changing. */
        ADAPTIVE_LADR
    }

    /**
     * The properties of the corpus, under {@code ladr4j.corpus}; similarity and vector indexes are fixed at creation.
     *
     * @param path the directory of the corpus, created if absent; setting it activates the auto-configuration
     * @param similarity the function that compares vectors; ignored if the application defines its own
     *     {@link io.github.mourtazaakil.ladr4j.core.corpus.Encoder}
     * @param graphDegree the maximum number of neighbors per document in the graph
     * @param vectorIndexes the vector indexes the corpus maintains, {@link Corpus.Config#DEFAULT_VECTOR_INDEXES} if
     *     empty; {@code HNSW_DENSE} and {@code RRF_HYBRID} need {@code HNSW}, the LADR strategies {@code NEIGHBOR_GRAPH}
     * @param encodingBatchSize the number of documents encoded per call to the embedding model
     */
    public record CorpusProperties(
            @Nullable Path path,
            VectorSimilarityFunction similarity,
            Integer graphDegree,
            Set<VectorIndex> vectorIndexes,
            Integer encodingBatchSize) {

        /** Applies the defaults to the properties that are not set. */
        public CorpusProperties {
            similarity = Objects.requireNonNullElse(similarity, SpringAiEncoder.DEFAULT_SIMILARITY);
            graphDegree = Objects.requireNonNullElse(graphDegree, Corpus.Config.DEFAULT_GRAPH_DEGREE);
            vectorIndexes = vectorIndexes == null || vectorIndexes.isEmpty()
                    ? Corpus.Config.DEFAULT_VECTOR_INDEXES
                    : vectorIndexes;
            encodingBatchSize =
                    Objects.requireNonNullElse(encodingBatchSize, Corpus.Config.DEFAULT_ENCODING_BATCH_SIZE);
        }
    }

    /**
     * The properties of the retriever, under {@code ladr4j.retriever}; an unset tuning parameter keeps the default of
     * the chosen strategy, and the parameters of other strategies are ignored.
     *
     * @param strategy how documents are retrieved, {@code ADAPTIVE_LADR} by default
     * @param limit the number of documents returned per query by the {@link Ladr4jDocumentRetriever}
     * @param seedCount the number of BM25 results used as seeds, for the LADR strategies
     * @param expansionWidth the number of best documents whose neighbors are explored, for {@code ADAPTIVE_LADR}
     * @param maxIterations the maximum number of exploration rounds, for {@code ADAPTIVE_LADR}
     * @param candidateCount the number of candidates per search, for {@code HNSW_DENSE} and {@code RRF_HYBRID}
     * @param rankConstant the constant of the reciprocal rank fusion, for {@code RRF_HYBRID}
     */
    public record RetrieverProperties(
            Strategy strategy,
            Integer limit,
            @Nullable Integer seedCount,
            @Nullable Integer expansionWidth,
            @Nullable Integer maxIterations,
            @Nullable Integer candidateCount,
            @Nullable Integer rankConstant) {

        /** Applies the defaults to the properties that are not set, except the tuning parameters of the strategies. */
        public RetrieverProperties {
            strategy = Objects.requireNonNullElse(strategy, Strategy.ADAPTIVE_LADR);
            limit = Objects.requireNonNullElse(limit, Ladr4jDocumentRetriever.DEFAULT_LIMIT);
        }
    }
}
