/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Expected values are computed by hand and cross-checked with {@code pytrec_eval} ({@code recall}). */
class RecallMetricTest {

    private static final Map<String, Integer> JUDGMENTS = Map.of("d1", 3, "d2", 2, "d3", 0, "d4", 1, "d9", 1);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    d3 d1 d5 d2 d4 | 1  | 0.0
                    d3 d1 d5 d2 d4 | 3  | 0.25
                    d3 d1 d5 d2 d4 | 5  | 0.75
                    d3 d1 d5 d2 d4 | 10 | 0.75
                    d1 d2 d4 d9    | 1  | 0.25
                    d1 d2 d4 d9    | 3  | 0.75
                    d1 d2 d4 d9    | 10 | 1.0
                    d5 d6 d3       | 10 | 0.0
                    """)
    void countsRelevantDocumentsWithinTheCutoff(String ranking, int k, double expected) {
        double score = RecallMetric.at(k).evaluate(List.of(ranking.split(" ")), JUDGMENTS);

        assertThat(score).isCloseTo(expected, within(1e-9));
    }

    @Test
    void scoresZeroForAnEmptyRankingAndForAQueryWithoutRelevantDocument() {
        var metric = RecallMetric.at(10);

        assertThat(metric.evaluate(List.of(), JUDGMENTS)).isZero();
        assertThat(metric.evaluate(List.of("a"), Map.of("a", 0))).isZero();
    }
}
