/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import java.nio.file.Path;
import java.util.List;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpringAiEncoderTest {

    private static final HashingEmbeddingModel MODEL = new HashingEmbeddingModel();

    @Test
    void usesCosineUnlessToldOtherwise() {
        assertThat(SpringAiEncoder.of(MODEL).similarity()).isEqualTo(VectorSimilarityFunction.COSINE);
        assertThat(SpringAiEncoder.of(MODEL, VectorSimilarityFunction.DOT_PRODUCT)
                        .similarity())
                .isEqualTo(VectorSimilarityFunction.DOT_PRODUCT);
    }

    @Test
    void encodesQueriesAndPassagesWithTheModelDimension() {
        var encoder = SpringAiEncoder.of(MODEL);

        assertThat(encoder.dimension()).isEqualTo(HashingEmbeddingModel.DIMENSION);
        assertThat(encoder.encodeQuery("capital of France")).hasSize(HashingEmbeddingModel.DIMENSION);
        assertThat(encoder.encodePassages(List.of("Paris", "Everest")))
                .hasSize(2)
                .allSatisfy(vector -> assertThat(vector).hasSize(HashingEmbeddingModel.DIMENSION));
    }

    @Test
    void backsACorpusThatFindsRelevantDocuments(@TempDir Path directory) {
        try (Corpus corpus = Corpus.open(directory, Corpus.Config.of(SpringAiEncoder.of(MODEL)))) {
            corpus.add(List.of(
                    Document.of("paris", "Paris is the capital of France"),
                    Document.of("everest", "Mount Everest is the highest mountain on Earth")));

            var hits = AdaptiveLadrRetriever.of(corpus)
                    .retrieve(Request.of("capital of France", 1))
                    .hits();

            assertThat(hits).hasSize(1);
            assertThat(hits.getFirst().document().id()).isEqualTo("paris");
        }
    }
}
