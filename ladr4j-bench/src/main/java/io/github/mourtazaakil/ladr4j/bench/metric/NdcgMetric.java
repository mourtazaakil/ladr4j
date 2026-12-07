/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Normalized discounted cumulative gain at a cutoff, as computed by {@code trec_eval} ({@code ndcg_cut}).
 *
 * <p>The gain of a document is its judgment, the discount of the document at rank {@code r} (starting at 1) is
 * {@code 1 / log2(r + 1)}, and the score is the discounted gain of the top {@code k} documents divided by the
 * discounted gain of the ideal ranking of the judged documents. Documents with a judgment of zero or less have no
 * gain.
 *
 * @param k the cutoff: only the top {@code k} documents of a ranking count, positive
 */
public record NdcgMetric(int k) implements Metric {

    private static final double LN_2 = Math.log(2);

    private static final String NAME = "nDCG";

    /**
     * Creates the metric.
     *
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public NdcgMetric {
        Cutoffs.require(k);
    }

    /**
     * Creates the metric.
     *
     * @param k the cutoff: only the top {@code k} documents of a ranking count
     * @return the metric
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public static NdcgMetric at(int k) {
        return new NdcgMetric(k);
    }

    @Override
    public String name() {
        return Cutoffs.label(NAME, k);
    }

    @Override
    public double evaluate(List<String> ranking, Map<String, Integer> judgments) {
        Objects.requireNonNull(ranking, "ranking");
        Objects.requireNonNull(judgments, "judgments");
        double dcg = 0;
        int depth = Math.min(k, ranking.size());
        for (int i = 0; i < depth; i++) {
            Integer judgment = judgments.get(ranking.get(i));
            if (judgment != null && judgment > 0) {
                dcg += judgment * discount(i + 1);
            }
        }
        double idealDcg = idealDcg(judgments);
        return idealDcg == 0 ? 0 : dcg / idealDcg;
    }

    /** Discounted gain of the ideal ranking: the positive judgments, best first, cut at {@code k}. */
    private double idealDcg(Map<String, Integer> judgments) {
        int[] gains = judgments.values().stream()
                .mapToInt(Integer::intValue)
                .filter(gain -> gain > 0)
                .toArray();
        Arrays.sort(gains);
        double idealDcg = 0;
        int depth = Math.min(k, gains.length);
        for (int i = 0; i < depth; i++) {
            idealDcg += gains[gains.length - 1 - i] * discount(i + 1);
        }
        return idealDcg;
    }

    /** The discount {@code 1 / log2(rank + 1)} of a rank that starts at 1. */
    private static double discount(int rank) {
        return LN_2 / Math.log(rank + 1);
    }
}
