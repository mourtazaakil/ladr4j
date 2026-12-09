/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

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
     * @param duration the time spent, including query encoding and the loading of the stored documents of the hits
     * @param searchDuration the part of {@code duration} spent before the stored documents of the hits were loaded:
     *     query encoding, candidate search and ranking. It makes retrievers comparable when what they return differs
     *     in size or when the store is slow; it is never longer than {@code duration}
     */
    public record Statistics(int seeds, int scored, int iterations, Duration duration, Duration searchDuration) {

        /**
         * Creates statistics.
         *
         * @throws NullPointerException if {@code duration} or {@code searchDuration} is {@code null}
         */
        public Statistics {
            Objects.requireNonNull(duration, "duration");
            Objects.requireNonNull(searchDuration, "searchDuration");
        }
    }
}
