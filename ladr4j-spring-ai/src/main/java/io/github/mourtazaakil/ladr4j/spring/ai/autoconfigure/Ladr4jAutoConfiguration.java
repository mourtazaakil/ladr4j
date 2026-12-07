/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai.autoconfigure;

import io.github.mourtazaakil.ladr4j.core.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.Encoder;
import io.github.mourtazaakil.ladr4j.core.ExactDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.HnswDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.github.mourtazaakil.ladr4j.core.RrfHybridRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.Ladr4jDocumentRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.SpringAiEncoder;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.nio.file.Path;
import java.util.Objects;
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
        return Corpus.open(
                path,
                Corpus.Config.of(encoder)
                        .withGraphDegree(corpus.graphDegree())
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
            case HNSW_DENSE -> HnswDenseRetriever.of(corpus, new HnswDenseRetriever.Config(retriever.candidateCount()));
            case RRF_HYBRID ->
                RrfHybridRetriever.of(
                        corpus, new RrfHybridRetriever.Config(retriever.candidateCount(), retriever.rankConstant()));
            case PROACTIVE_LADR ->
                ProactiveLadrRetriever.of(corpus, new ProactiveLadrRetriever.Config(retriever.seedCount()));
            case ADAPTIVE_LADR ->
                AdaptiveLadrRetriever.of(
                        corpus,
                        new AdaptiveLadrRetriever.Config(
                                retriever.seedCount(), retriever.expansionWidth(), retriever.maxIterations()));
        };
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
