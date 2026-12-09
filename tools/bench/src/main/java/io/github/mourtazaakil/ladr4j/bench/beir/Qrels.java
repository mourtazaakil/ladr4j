/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import io.github.mourtazaakil.ladr4j.bench.metric.Metric;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * The relevance judgments of a set of queries.
 *
 * <p>A judgment is the graded relevance of a document for a query; a document is relevant when its judgment is
 * strictly positive, and a document without judgment is not relevant.
 *
 * @param judgments the judged documents with their relevance, by query id; not empty; the maps are copied and
 *     immutable, and the outer one iterates in the order of the ids
 */
public record Qrels(Map<String, Map<String, Integer>> judgments) {

    /**
     * Creates the judgments.
     *
     * @throws NullPointerException if the map or one of its keys or values is {@code null}
     * @throws IllegalArgumentException if the map is empty
     */
    public Qrels {
        Objects.requireNonNull(judgments, "judgments");
        if (judgments.isEmpty()) {
            throw new IllegalArgumentException("judgments must not be empty");
        }
        var copy = new TreeMap<String, Map<String, Integer>>();
        judgments.forEach((queryId, documents) -> copy.put(queryId, Map.copyOf(documents)));
        judgments = Collections.unmodifiableMap(copy);
    }

    /**
     * Returns the judgments of some queries only.
     *
     * @param queryIds the ids of the queries kept
     * @return the judgments of those of these queries that have some
     * @throws IllegalArgumentException if none of these queries has a judgment
     */
    public Qrels restrictedTo(Set<String> queryIds) {
        var kept = new HashMap<String, Map<String, Integer>>();
        queryIds.forEach(queryId -> {
            var documents = judgments.get(queryId);
            if (documents != null) {
                kept.put(queryId, documents);
            }
        });
        return new Qrels(kept);
    }

    /**
     * Returns the judgments of one query.
     *
     * @param queryId the id of the query
     * @return the relevance by document id; empty when the query has no judgments
     */
    public Map<String, Integer> forQuery(String queryId) {
        return judgments.getOrDefault(queryId, Map.of());
    }

    /**
     * Averages a metric over all the queries that have judgments.
     *
     * <p>A query without ranking counts as an empty ranking and scores {@code 0}; rankings of queries without
     * judgments are ignored.
     *
     * @param metric the metric to evaluate
     * @param rankings the ranked document ids, best first, by query id
     * @return the mean score over the judged queries, in {@code [0, 1]}
     * @throws NullPointerException if an argument is {@code null}
     */
    public double mean(Metric metric, Map<String, List<String>> rankings) {
        Objects.requireNonNull(metric, "metric");
        Objects.requireNonNull(rankings, "rankings");
        double sum = 0;
        for (var entry : judgments.entrySet()) {
            var ranking = rankings.getOrDefault(entry.getKey(), List.of());
            sum += metric.evaluate(ranking, entry.getValue());
        }
        return sum / judgments.size();
    }
}
