/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import java.util.Map;

/** What the metrics of this package share: the cutoff and the reading of a judgment. */
final class Cutoffs {

    private static final String SEPARATOR = "@";

    private Cutoffs() {}

    /**
     * Returns the name of a metric at a cutoff, for example {@code "nDCG@10"}.
     *
     * @param metric the name of the metric without cutoff
     * @param k the cutoff
     * @return the name
     */
    static String label(String metric, int k) {
        return metric + SEPARATOR + k;
    }

    /**
     * Returns {@code k} if it is strictly positive.
     *
     * @param k the cutoff to check
     * @return {@code k}
     * @throws IllegalArgumentException if {@code k} is zero or negative
     */
    static int require(int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("k must be positive, but was " + k);
        }
        return k;
    }

    /** Returns the gain of a document: its judgment when strictly positive, else zero. */
    static int gain(Map<String, Integer> judgments, String documentId) {
        return Math.max(0, judgments.getOrDefault(documentId, 0));
    }

    /** Tells whether a document is relevant, that is, its judgment is strictly positive. */
    static boolean relevant(Map<String, Integer> judgments, String documentId) {
        return gain(judgments, documentId) > 0;
    }
}
