/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.retrieval.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.spring.ai.HashingEmbeddingModel;
import io.github.mourtazaakil.ladr4j.spring.ai.Ladr4jDocumentRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.SpringAiEncoder;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.rag.Query;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class Ladr4jAutoConfigurationTest {

    private static final String PATH_PROPERTY = "ladr4j.corpus.path=";
    private static final String STRATEGY_PROPERTY = "ladr4j.retriever.strategy=";
    private static final String VECTOR_INDEXES_PROPERTY = "ladr4j.corpus.vector-indexes=";
    // The documented span name, part of the telemetry contract (docs/design.md#telemetry).
    private static final String RETRIEVE_SPAN = "ladr4j.retrieve";

    @TempDir
    Path directory;

    private ApplicationContextRunner runner;

    @BeforeEach
    void createRunner() {
        runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(Ladr4jAutoConfiguration.class))
                .withBean(EmbeddingModel.class, HashingEmbeddingModel::new);
    }

    @Test
    void createsTheBeansWhenTheCorpusPathIsSet() {
        runner.withPropertyValues(PATH_PROPERTY + directory).run(context -> {
            assertThat(context).hasSingleBean(Corpus.class);
            assertThat(context).hasSingleBean(Retriever.class);
            assertThat(context).hasSingleBean(Ladr4jDocumentRetriever.class);
        });
    }

    @Test
    void backsOffWithoutACorpusPath() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(Corpus.class);
            assertThat(context).doesNotHaveBean(Retriever.class);
            assertThat(context).doesNotHaveBean(Ladr4jDocumentRetriever.class);
        });
    }

    @Test
    void choosesTheRetrieverWithTheStrategyProperty() {
        runner.withPropertyValues(PATH_PROPERTY + directory, STRATEGY_PROPERTY + "bm25")
                .run(context -> assertThat(context.getBean(Retriever.class)).isInstanceOf(Bm25Retriever.class));
    }

    @ParameterizedTest
    @EnumSource(Ladr4jProperties.Strategy.class)
    void startsEveryStrategyWithItsOwnDefaults(Ladr4jProperties.Strategy strategy) {
        runner.withPropertyValues(
                        PATH_PROPERTY + directory,
                        STRATEGY_PROPERTY + strategy,
                        VECTOR_INDEXES_PROPERTY + "neighbor-graph,hnsw")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(Retriever.class));
    }

    @Test
    void maintainsTheNeighborGraphOnlyUnlessToldOtherwise() {
        runner.withPropertyValues(PATH_PROPERTY + directory)
                .run(context -> assertThat(
                                context.getBean(Corpus.class).config().vectorIndexes())
                        .containsExactly(VectorIndex.NEIGHBOR_GRAPH));
    }

    @Test
    void failsToStartAnHnswStrategyOverACorpusWithoutHnsw() {
        runner.withPropertyValues(PATH_PROPERTY + directory, STRATEGY_PROPERTY + "hnsw-dense")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .rootCause()
                        .hasMessageContaining("HNSW"));
    }

    @Test
    void failsToStartWhenATuningPropertyOfTheChosenStrategyIsInvalid() {
        runner.withPropertyValues(
                        PATH_PROPERTY + directory,
                        STRATEGY_PROPERTY + "proactive-ladr",
                        "ladr4j.retriever.seed-count=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void backsOffForABeanTheApplicationDefines() {
        Retriever custom = request -> {
            throw new UnsupportedOperationException();
        };
        runner.withPropertyValues(PATH_PROPERTY + directory)
                .withBean(Retriever.class, () -> custom)
                .run(context -> assertThat(context.getBean(Retriever.class)).isSameAs(custom));
    }

    @Test
    void closesTheCorpusWhenTheContextCloses() {
        runner.withPropertyValues(PATH_PROPERTY + directory)
                .run(context -> assertThat(context).hasNotFailed());

        // The write lock is released only if the corpus was closed.
        try (Corpus reopened =
                Corpus.open(directory, Corpus.Config.of(SpringAiEncoder.of(new HashingEmbeddingModel())))) {
            assertThat(reopened.size()).isZero();
        }
    }

    @Test
    void tracesRetrievalsWithTheApplicationsOpenTelemetry() {
        var exporter = InMemorySpanExporter.create();
        var tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build();
        OpenTelemetry openTelemetry =
                OpenTelemetrySdk.builder().setTracerProvider(tracerProvider).build();

        runner.withPropertyValues(PATH_PROPERTY + directory)
                .withBean(OpenTelemetry.class, () -> openTelemetry)
                .run(context -> {
                    context.getBean(Ladr4jDocumentRetriever.class).retrieve(new Query("capital of France"));

                    assertThat(exporter.getFinishedSpanItems())
                            .extracting(SpanData::getName)
                            .contains(RETRIEVE_SPAN);
                });
        tracerProvider.close();
    }
}
