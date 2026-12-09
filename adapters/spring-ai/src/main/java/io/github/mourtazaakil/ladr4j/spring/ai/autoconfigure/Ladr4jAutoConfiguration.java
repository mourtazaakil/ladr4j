/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai.autoconfigure;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ExactDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.HnswDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.RrfHybridRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.Ladr4jDocumentRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.SpringAiEncoder;
import io.github.mourtazaakil.ladr4j.spring.ai.autoconfigure.Ladr4jProperties.RetrieverProperties;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Spring Boot auto-configuration of ladr4j, active when {@code ladr4j.corpus.path} is set.
 *
 * <p>It defines, each one only if the application has not defined a bean of the same type:
 *
 * <ul>
 *   <li>an {@link Encoder}, backed by the application's {@link EmbeddingModel};
 *   <li>a {@link Corpus} at the configured path, closed when the application context closes;
 *   <li>a {@link Retriever} of the configured strategy;
 *   <li>a {@link Ladr4jDocumentRetriever} for Spring AI's modular RAG.
 * </ul>
 *
 * <p>The application must provide an {@link EmbeddingModel} bean (or its own {@link Encoder}): when the corpus path is
 * set and there is neither, the application fails to start instead of silently running without retrieval.
 *
 * @see Ladr4jProperties
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = Ladr4jProperties.PREFIX, name = Ladr4jProperties.CORPUS_PATH)
@EnableConfigurationProperties(Ladr4jProperties.class)
public class Ladr4jAutoConfiguration {

    /** Creates the auto-configuration; called by Spring. */
    public Ladr4jAutoConfiguration() {}

    /**
     * Defines the encoder of the corpus.
     *
     * @param embeddingModel the application's embedding model
     * @param properties the properties
     * @return the encoder
     */
    @Bean
    @ConditionalOnMissingBean(Encoder.class)
    public Encoder ladr4jEncoder(EmbeddingModel embeddingModel, Ladr4jProperties properties) {
        return SpringAiEncoder.of(embeddingModel, properties.corpus().similarity());
    }

    /**
     * Defines the corpus.
     *
     * @param encoder the encoder
     * @param properties the properties
     * @param openTelemetry the application's {@link OpenTelemetry}, if it defines one; otherwise the global instance, or
     *     a no-op one if none is registered
     * @return the corpus, which Spring closes on shutdown because it is {@link AutoCloseable}
     */
    @Bean
    @ConditionalOnMissingBean(Corpus.class)
    public Corpus ladr4jCorpus(
            Encoder encoder, Ladr4jProperties properties, ObjectProvider<OpenTelemetry> openTelemetry) {
        var corpus = properties.corpus();
        Path path = Objects.requireNonNull(corpus.path(), Ladr4jProperties.CORPUS_PATH);
        var indexes = corpus.vectorIndexes().toArray(VectorIndex[]::new);
        return Corpus.open(
                path,
                Corpus.Config.of(encoder)
                        .withGraphDegree(corpus.graphDegree())
                        .withVectorIndexes(indexes[0], Arrays.copyOfRange(indexes, 1, indexes.length))
                        .withEncodingBatchSize(corpus.encodingBatchSize())
                        .withOpenTelemetry(openTelemetry.getIfAvailable(GlobalOpenTelemetry::getOrNoop)));
    }

    /**
     * Defines the retriever.
     *
     * @param corpus the corpus
     * @param properties the properties
     * @return the retriever of the configured strategy
     */
    @Bean
    @ConditionalOnMissingBean(Retriever.class)
    public Retriever ladr4jRetriever(Corpus corpus, Ladr4jProperties properties) {
        var retriever = properties.retriever();
        return switch (retriever.strategy()) {
            case BM25 -> Bm25Retriever.of(corpus);
            case EXACT_DENSE -> ExactDenseRetriever.of(corpus);
            case HNSW_DENSE -> HnswDenseRetriever.of(corpus, hnswConfig(retriever));
            case RRF_HYBRID -> RrfHybridRetriever.of(corpus, rrfHybridConfig(retriever));
            case PROACTIVE_LADR -> ProactiveLadrRetriever.of(corpus, proactiveLadrConfig(retriever));
            case ADAPTIVE_LADR -> AdaptiveLadrRetriever.of(corpus, adaptiveLadrConfig(retriever));
        };
    }

    private static HnswDenseRetriever.Config hnswConfig(RetrieverProperties properties) {
        return apply(
                HnswDenseRetriever.Config.defaults(),
                properties.candidateCount(),
                HnswDenseRetriever.Config::withCandidateCount);
    }

    private static RrfHybridRetriever.Config rrfHybridConfig(RetrieverProperties properties) {
        var config = apply(
                RrfHybridRetriever.Config.defaults(),
                properties.candidateCount(),
                RrfHybridRetriever.Config::withCandidateCount);
        return apply(config, properties.rankConstant(), RrfHybridRetriever.Config::withRankConstant);
    }

    private static ProactiveLadrRetriever.Config proactiveLadrConfig(RetrieverProperties properties) {
        return apply(
                ProactiveLadrRetriever.Config.defaults(),
                properties.seedCount(),
                ProactiveLadrRetriever.Config::withSeedCount);
    }

    private static AdaptiveLadrRetriever.Config adaptiveLadrConfig(RetrieverProperties properties) {
        var config = apply(
                AdaptiveLadrRetriever.Config.defaults(),
                properties.seedCount(),
                AdaptiveLadrRetriever.Config::withSeedCount);
        config = apply(config, properties.expansionWidth(), AdaptiveLadrRetriever.Config::withExpansionWidth);
        return apply(config, properties.maxIterations(), AdaptiveLadrRetriever.Config::withMaxIterations);
    }

    /** Applies {@code value} to {@code config} with {@code with}, or returns {@code config} if the value is unset. */
    private static <C> C apply(C config, @Nullable Integer value, BiFunction<C, Integer, C> with) {
        return value == null ? config : with.apply(config, value);
    }

    /**
     * Defines the document retriever for Spring AI.
     *
     * @param retriever the retriever
     * @param properties the properties
     * @return the document retriever
     */
    @Bean
    @ConditionalOnMissingBean(Ladr4jDocumentRetriever.class)
    public Ladr4jDocumentRetriever ladr4jDocumentRetriever(Retriever retriever, Ladr4jProperties properties) {
        return Ladr4jDocumentRetriever.of(retriever, properties.retriever().limit());
    }
}
