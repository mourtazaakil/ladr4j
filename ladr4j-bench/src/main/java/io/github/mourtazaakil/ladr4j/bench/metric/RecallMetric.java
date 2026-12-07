/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Recall at a cutoff, as computed by {@code trec_eval} ({@code recall_k}).
 *
 * <p>The score is the number of relevant documents among the top {@code k} divided by the number of relevant
 * documents of the query.
 *
 * @param k the cutoff: only the top {@code k} documents of a ranking count, positive
 */
public record RecallMetric(int k) implements Metric {

    private static final String NAME = "Recall";

    /**
     * Creates the metric.
     *
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public RecallMetric {
        Cutoffs.require(k);
    }

    /**
     * Creates the metric.
     *
     * @param k the cutoff: only the top {@code k} documents of a ranking count
     * @return the metric
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public static RecallMetric at(int k) {
        return new RecallMetric(k);
    }

    @Override
    public String name() {
        return Cutoffs.label(NAME, k);
    }

    @Override
    public double evaluate(List<String> ranking, Map<String, Integer> judgments) {
        Objects.requireNonNull(ranking, "ranking");
        Objects.requireNonNull(judgments, "judgments");
        int relevant = 0;
        for (int judgment : judgments.values()) {
            if (judgment > 0) {
                relevant++;
            }
        }
        if (relevant == 0) {
            return 0;
        }
        int retrieved = 0;
        int depth = Math.min(k, ranking.size());
        for (int i = 0; i < depth; i++) {
            Integer judgment = judgments.get(ranking.get(i));
            if (judgment != null && judgment > 0) {
                retrieved++;
            }
        }
        return (double) retrieved / relevant;
    }
}
