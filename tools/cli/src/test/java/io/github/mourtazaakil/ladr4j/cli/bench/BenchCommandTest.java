/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.beir.Qrels;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BenchCommandTest {

    private static final BeirDataset DATA = new BeirDataset(
            "sample",
            List.of(Document.of("d1", "same text"), Document.of("d2", "other")),
            Map.of("q1", "same text"),
            new Qrels(Map.of("q1", Map.of("d1", 1))));

    @Test
    void countsAQueryAndAPassageOfTheSameTextAsTwoVectors() {
        assertThat(BenchCommand.requestedVectors(DATA, List.of(), 2)).isEqualTo(3);
    }

    @Test
    void countsOnlyTheQueriesWhenNoCorpusWasBuilt() {
        assertThat(BenchCommand.requestedVectors(DATA, List.of("same text", "warm"), 0))
                .isEqualTo(2);
    }
}
