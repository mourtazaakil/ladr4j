/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.langchain4j;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.nio.file.Path;
import java.util.List;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Langchain4jEncoderTest {

    private static final int DIMENSION = 64;

    // A LangChain4j model that delegates to the hashing encoder.
    private static final EmbeddingModel MODEL = new EmbeddingModel() {
        private final HashingEncoder delegate = new HashingEncoder(DIMENSION, VectorSimilarityFunction.COSINE);

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            return Response.from(delegate
                    .encodePassages(segments.stream().map(TextSegment::text).toList())
                    .stream()
                    .map(Embedding::from)
                    .toList());
        }
    };

    @Test
    void usesCosineUnlessToldOtherwise() {
        assertThat(Langchain4jEncoder.of(MODEL).similarity()).isEqualTo(VectorSimilarityFunction.COSINE);
        assertThat(Langchain4jEncoder.of(MODEL, VectorSimilarityFunction.DOT_PRODUCT)
                        .similarity())
                .isEqualTo(VectorSimilarityFunction.DOT_PRODUCT);
    }

    @Test
    void encodesQueriesAndPassagesWithTheModelDimension() {
        var encoder = Langchain4jEncoder.of(MODEL);

        assertThat(encoder.dimension()).isEqualTo(DIMENSION);
        assertThat(encoder.encodeQuery("capital of France")).hasSize(DIMENSION);
        List<float[]> passages = encoder.encodePassages(List.of("Paris", "Everest"));
        assertThat(passages).hasSize(2).allSatisfy(vector -> assertThat(vector).hasSize(DIMENSION));
    }

    @Test
    void backsACorpusThatFindsRelevantDocuments(@TempDir Path directory) {
        try (Corpus corpus = Corpus.open(directory, Corpus.Config.of(Langchain4jEncoder.of(MODEL)))) {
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
