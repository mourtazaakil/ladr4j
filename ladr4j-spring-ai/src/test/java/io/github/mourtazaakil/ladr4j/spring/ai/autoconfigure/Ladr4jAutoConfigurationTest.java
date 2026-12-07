/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.github.mourtazaakil.ladr4j.spring.ai.HashingEmbeddingModel;
import io.github.mourtazaakil.ladr4j.spring.ai.Ladr4jDocumentRetriever;
import io.github.mourtazaakil.ladr4j.spring.ai.SpringAiEncoder;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class Ladr4jAutoConfigurationTest {

    private static final String PATH_PROPERTY = "ladr4j.corpus.path=";
    private static final String STRATEGY_PROPERTY = "ladr4j.retriever.strategy=";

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
}
