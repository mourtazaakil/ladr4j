/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** How the LADR retrievers choose their seeds from the terms of the query. */
class SeedingTest {

    private static final int DIMENSION = 32;
    private static final int DOCUMENT_COUNT = 400;
    private static final int RARE_DOCUMENT_COUNT = 3;
    private static final int LIMIT = 10;

    @TempDir
    static Path path;

    private static Corpus corpus;

    /** Every document says "common"; the first few also say "needle"; half also say "frequent". */
    @BeforeAll
    static void createCorpus() {
        corpus = Corpus.open(
                path, Corpus.Config.of(new HashingEncoder(DIMENSION)).withGraphDegree(8));
        List<Document> documents = new ArrayList<>();
        for (int position = 0; position < DOCUMENT_COUNT; position++) {
            String text = "common topic" + position + (position % 2 == 0 ? " frequent" : "")
                    + (position < RARE_DOCUMENT_COUNT ? " needle" : "");
            documents.add(Document.of("doc-" + position, text));
        }
        corpus.add(documents);
    }

    @AfterAll
    static void closeCorpus() {
        corpus.close();
    }

    static Stream<Arguments> retrievers() {
        return Stream.of(
                Arguments.argumentSet("proactive LADR", (Function<Corpus, Retriever>) ProactiveLadrRetriever::of),
                Arguments.argumentSet("adaptive LADR", (Function<Corpus, Retriever>) AdaptiveLadrRetriever::of));
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void aQueryMadeOnlyOfFrequentTermsStillHasSeeds(Function<Corpus, Retriever> factory) {
        Response response = factory.apply(corpus).retrieve(Request.of("common frequent", LIMIT));

        assertThat(response.statistics().seeds()).isPositive();
        assertThat(response.hits()).hasSize(LIMIT);
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void frequentTermsAreNotUsedToFindSeedsWhenARareTermExists(Function<Corpus, Retriever> factory) {
        Response response = factory.apply(corpus).retrieve(Request.of("common frequent needle", LIMIT));

        // Seeds come from "needle" alone; scoring every term would have found a hundred seeds.
        assertThat(response.statistics().seeds()).isEqualTo(RARE_DOCUMENT_COUNT);
    }
}
