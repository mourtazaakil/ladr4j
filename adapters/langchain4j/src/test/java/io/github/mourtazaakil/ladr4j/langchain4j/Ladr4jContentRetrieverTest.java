/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.langchain4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.query.Query;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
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

class Ladr4jContentRetrieverTest {

    private static final int DIMENSION = 64;
    private static final String SOURCE_KEY = "source";

    @TempDir
    Path directory;

    private Corpus corpus;
    private Ladr4jContentRetriever contentRetriever;

    @BeforeEach
    void openCorpus() {
        corpus = Corpus.open(
                directory, Corpus.Config.of(new HashingEncoder(DIMENSION, VectorSimilarityFunction.DOT_PRODUCT)));
        corpus.add(List.of(
                Document.of("paris", "Paris is the capital of France", Map.of(SOURCE_KEY, "geography.md")),
                Document.of("everest", "Mount Everest is the highest mountain on Earth"),
                Document.of("python", "Python is a programming language")));
        contentRetriever = Ladr4jContentRetriever.of(AdaptiveLadrRetriever.of(corpus), 2);
    }

    @AfterEach
    void closeCorpus() {
        corpus.close();
    }

    @Test
    void returnsTheRelevantDocumentFirstWithItsIdTextMetadataAndScore() {
        List<Content> contents = contentRetriever.retrieve(Query.from("capital of France"));

        Content best = contents.getFirst();
        assertThat(best.textSegment().text()).isEqualTo("Paris is the capital of France");
        assertThat(best.textSegment().metadata().getString(Ladr4jContentRetriever.DOCUMENT_ID))
                .isEqualTo("paris");
        assertThat(best.textSegment().metadata().getString(SOURCE_KEY)).isEqualTo("geography.md");
        assertThat(best.metadata()).containsEntry(ContentMetadata.EMBEDDING_ID, "paris");
        assertThat(best.metadata().get(ContentMetadata.SCORE)).isInstanceOf(Double.class);
    }

    @Test
    void returnsAtMostTheLimitOfContentsMostRelevantFirst() {
        List<Content> contents = contentRetriever.retrieve(Query.from("capital of France"));

        assertThat(contents).hasSizeLessThanOrEqualTo(2);
        List<Double> scores = contents.stream()
                .map(content -> (Double) content.metadata().get(ContentMetadata.SCORE))
                .toList();
        assertThat(scores).isSortedAccordingTo(Comparator.reverseOrder());
    }

    @Test
    void rejectsAnInvalidLimit() {
        var retriever = AdaptiveLadrRetriever.of(corpus);
        assertThatThrownBy(() -> Ladr4jContentRetriever.of(retriever, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
