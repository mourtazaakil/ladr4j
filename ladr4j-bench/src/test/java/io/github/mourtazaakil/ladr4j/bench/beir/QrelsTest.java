/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import io.github.mourtazaakil.ladr4j.bench.metric.MrrMetric;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class QrelsTest {

    private final Qrels qrels = new Qrels(Map.of("q1", Map.of("a", 1), "q2", Map.of("b", 1), "q3", Map.of("c", 1)));

    @Test
    void averagesOverAllJudgedQueriesAndCountsMissingRankingsAsZero() {
        var rankings = Map.of(
                "q1", List.of("a"),
                "q2", List.of("x", "b"),
                "unjudged", List.of("z"));

        double mean = qrels.mean(MrrMetric.at(10), rankings);

        assertThat(mean).isCloseTo((1.0 + 0.5 + 0.0) / 3, within(1e-9));
    }

    @Test
    void returnsNoJudgmentsForAnUnknownQuery() {
        assertThat(qrels.judgments("unknown")).isEmpty();
        assertThat(qrels.judgments("q1")).containsEntry("a", 1);
    }

    @Test
    void rejectsEmptyJudgments() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Qrels(Map.of()));
    }
}
