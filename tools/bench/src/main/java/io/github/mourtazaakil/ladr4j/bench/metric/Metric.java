/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.metric;

import java.util.List;
import java.util.Map;

/**
 * An information-retrieval metric, evaluated for one query.
 *
 * <p>Metrics follow the definitions of {@code trec_eval}, {@code pytrec_eval} and BEIR. A document is relevant when
 * its judgment is strictly positive; a document without judgment is not relevant. Implementations are immutable and
 * thread-safe.
 */
public interface Metric {

    /**
     * Returns the name of the metric, including its cutoff, for example {@code "nDCG@10"}.
     *
     * @return the name, not blank
     */
    String name();

    /**
     * Returns the cutoff: only the top {@code k} documents of a ranking count.
     *
     * @return the cutoff, strictly positive
     */
    int k();

    /**
     * Scores the ranking returned for one query.
     *
     * @param ranking the ids of the retrieved documents, best first, without duplicates; may be empty
     * @param judgments the graded relevance of the judged documents of the query, by document id
     * @return the score, in {@code [0, 1]}; {@code 0} when the ranking is empty or the query has no relevant document
     * @throws NullPointerException if an argument is {@code null}
     */
    double evaluate(List<String> ranking, Map<String, Integer> judgments);
}
