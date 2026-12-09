/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Expected values are computed by hand and cross-checked with {@code pytrec_eval} ({@code ndcg_cut}). */
class NdcgMetricTest {

    private static final Map<String, Integer> JUDGMENTS = Map.of("d1", 3, "d2", 2, "d3", 0, "d4", 1, "d9", 1);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    d3 d1 d5 d2 d4 | 1  | 0.0
                    d3 d1 d5 d2 d4 | 3  | 0.397489522292
                    d3 d1 d5 d2 d4 | 5  | 0.604905800296
                    d3 d1 d5 d2 d4 | 10 | 0.604905800296
                    d1 d2 d4 d9    | 1  | 1.0
                    d1 d2 d4 d9    | 3  | 1.0
                    d1 d2 d4 d9    | 10 | 1.0
                    d5 d6 d3       | 10 | 0.0
                    """)
    void matchesTrecEvalOnGradedJudgments(String ranking, int k, double expected) {
        double score = NdcgMetric.at(k).evaluate(List.of(ranking.split(" ")), JUDGMENTS);

        assertThat(score).isCloseTo(expected, within(1e-9));
    }

    @Test
    void ranksOfEquallyRelevantDocumentsDoNotChangeTheScoreOfAnIdealRanking() {
        var judgments = Map.of("a", 1, "b", 1);

        var metric = NdcgMetric.at(10);

        assertThat(metric.evaluate(List.of("a", "b"), judgments))
                .isCloseTo(metric.evaluate(List.of("b", "a"), judgments), within(1e-9))
                .isCloseTo(1.0, within(1e-9));
    }

    @Test
    void scoresZeroForAnEmptyRankingAndForAQueryWithoutRelevantDocument() {
        var metric = NdcgMetric.at(10);

        assertThat(metric.evaluate(List.of(), JUDGMENTS)).isZero();
        assertThat(metric.evaluate(List.of("a"), Map.of("a", 0))).isZero();
    }

    @Test
    void rejectsANonPositiveCutoff() {
        assertThatIllegalArgumentException().isThrownBy(() -> NdcgMetric.at(0));
    }
}
