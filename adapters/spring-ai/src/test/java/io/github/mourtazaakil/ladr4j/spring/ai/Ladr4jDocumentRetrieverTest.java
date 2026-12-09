/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;

class Ladr4jDocumentRetrieverTest {

    private static final int DIMENSION = 64;
    private static final String SOURCE_KEY = "source";

    @TempDir
    Path directory;

    private Corpus corpus;
    private Ladr4jDocumentRetriever documentRetriever;

    @BeforeEach
    void openCorpus() {
        corpus = Corpus.open(
                directory, Corpus.Config.of(new HashingEncoder(DIMENSION, VectorSimilarityFunction.DOT_PRODUCT)));
        corpus.add(List.of(
                ladr4jDocument("paris", "Paris is the capital of France", Map.of(SOURCE_KEY, "geography.md")),
                ladr4jDocument("everest", "Mount Everest is the highest mountain on Earth", Map.of()),
                ladr4jDocument("python", "Python is a programming language", Map.of())));
        documentRetriever = Ladr4jDocumentRetriever.of(AdaptiveLadrRetriever.of(corpus), 2);
    }

    private static io.github.mourtazaakil.ladr4j.core.corpus.Document ladr4jDocument(
            String id, String text, Map<String, String> metadata) {
        return io.github.mourtazaakil.ladr4j.core.corpus.Document.of(id, text, metadata);
    }

    @AfterEach
    void closeCorpus() {
        corpus.close();
    }

    @Test
    void returnsTheRelevantDocumentFirstWithItsIdTextMetadataAndScore() {
        List<Document> documents = documentRetriever.retrieve(new Query("capital of France"));

        Document best = documents.getFirst();
        assertThat(best.getId()).isEqualTo("paris");
        assertThat(best.getText()).isEqualTo("Paris is the capital of France");
        assertThat(best.getMetadata()).containsEntry(SOURCE_KEY, "geography.md");
        assertThat(best.getScore()).isNotNull();
    }

    @Test
    void returnsAtMostTheLimitOfDocumentsMostRelevantFirst() {
        List<Document> documents = documentRetriever.retrieve(new Query("capital of France"));

        assertThat(documents).hasSizeLessThanOrEqualTo(2);
        assertThat(documents.stream().map(Document::getScore).toList()).isSortedAccordingTo(Comparator.reverseOrder());
    }

    @Test
    void rejectsAnInvalidLimit() {
        var retriever = AdaptiveLadrRetriever.of(corpus);
        assertThatThrownBy(() -> Ladr4jDocumentRetriever.of(retriever, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
