/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Mean reciprocal rank at a cutoff, evaluated for one query: the reciprocal rank of the first relevant document.
 *
 * <p>The score is {@code 1 / r} when the first relevant document is at rank {@code r <= k} (ranks start at 1), and
 * {@code 0} when none of the top {@code k} documents is relevant. Averaged over queries, it is the mean reciprocal
 * rank ({@code recip_rank} in {@code trec_eval}, cut at {@code k}).
 *
 * @param k the cutoff: only the top {@code k} documents of a ranking count, positive
 */
public record MrrMetric(int k) implements Metric {

    private static final String NAME = "MRR";

    /**
     * Creates the metric.
     *
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public MrrMetric {
        Cutoffs.require(k);
    }

    /**
     * Creates the metric.
     *
     * @param k the cutoff: only the top {@code k} documents of a ranking count
     * @return the metric
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public static MrrMetric at(int k) {
        return new MrrMetric(k);
    }

    @Override
    public String name() {
        return Cutoffs.label(NAME, k);
    }

    @Override
    public double evaluate(List<String> ranking, Map<String, Integer> judgments) {
        Objects.requireNonNull(ranking, "ranking");
        Objects.requireNonNull(judgments, "judgments");
        int depth = Math.min(k, ranking.size());
        for (int i = 0; i < depth; i++) {
            Integer judgment = judgments.get(ranking.get(i));
            if (judgment != null && judgment > 0) {
                return 1.0 / (i + 1);
            }
        }
        return 0;
    }
}
