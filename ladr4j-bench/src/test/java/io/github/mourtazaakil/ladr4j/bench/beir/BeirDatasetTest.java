/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.Document;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BeirDatasetTest {

    private static BeirDataset dataset;

    @BeforeAll
    static void loadFixture() throws URISyntaxException {
        var directory = Path.of(Objects.requireNonNull(BeirDatasetTest.class.getResource("/beir/tiny"))
                .toURI());
        dataset = BeirDataset.load(directory, "test");
    }

    @Test
    void joinsTitleAndTextAsBeirDoes() {
        assertThat(dataset.name()).isEqualTo("tiny");
        assertThat(dataset.corpus())
                .containsExactly(
                        Document.of("d1", "First title First text."),
                        Document.of("d2", "Second text without title."),
                        Document.of("d3", "Only a title"),
                        Document.of("d4", "Fourth Fourth text."));
    }

    @Test
    void keepsOnlyQueriesWithJudgmentsInTheSplit() {
        assertThat(dataset.queries()).containsOnlyKeys("q1", "q2").containsEntry("q1", "first query");
    }

    @Test
    void readsGradedJudgmentsOfTheSplit() {
        assertThat(dataset.qrels().judgments("q1")).containsOnly(entry("d1", 2), entry("d2", 1), entry("d4", 0));
        assertThat(dataset.qrels().judgments("q2")).containsOnly(entry("d3", 1));
    }

    private static Entry<String, Integer> entry(String documentId, int relevance) {
        return Map.entry(documentId, relevance);
    }
}
