/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * The answer of a {@link Retriever} to a {@link Request}.
 *
 * @param hits the documents found, most relevant first, at most {@link Request#limit()}; immutable
 * @param statistics how the answer was computed
 */
public record Response(List<Hit> hits, Statistics statistics) {

    /**
     * Creates a response.
     *
     * @throws NullPointerException if an argument is {@code null}
     */
    public Response {
        hits = List.copyOf(hits);
        Objects.requireNonNull(statistics, "statistics");
    }

    /**
     * How a response was computed. The values that do not apply to a retriever are zero.
     *
     * @param seeds the number of documents found by BM25 to start from
     * @param scored the number of documents whose vector was compared to the query vector
     * @param iterations the number of graph exploration rounds
     * @param duration the time spent, including query encoding
     */
    public record Statistics(int seeds, int scored, int iterations, Duration duration) {

        /**
         * Creates statistics.
         *
         * @throws NullPointerException if {@code duration} is {@code null}
         */
        public Statistics {
            Objects.requireNonNull(duration, "duration");
        }
    }
}
