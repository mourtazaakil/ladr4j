/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.beir.Qrels;
import io.github.mourtazaakil.ladr4j.bench.metric.Metric;
import io.github.mourtazaakil.ladr4j.bench.metric.RecallMetric;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.Response;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BenchmarkTest {

    private static final int LIMIT = 10;
    private static final List<Metric> METRICS = List.of(RecallMetric.at(LIMIT));
    private static final Response EMPTY =
            new Response(List.of(), new Response.Statistics(0, 0, 0, Duration.ZERO, Duration.ZERO));

    private static BeirDataset dataset() {
        Map<String, String> queries = Map.of("q1", "one", "q2", "two", "q3", "three");
        Map<String, Map<String, Integer>> judgments =
                Map.of("q1", Map.of("d", 1), "q2", Map.of("d", 1), "q3", Map.of("d", 1));
        return new BeirDataset("sample", List.of(Document.of("d", "text")), queries, new Qrels(judgments));
    }

    private static Retriever recording(List<String> queries) {
        return request -> {
            queries.add(request.query());
            return EMPTY;
        };
    }

    @Test
    void warmsUpOnTheSpareQueriesBeforeMeasuringEveryMeasuredQuery() {
        List<String> seen = new ArrayList<>();

        Benchmark.of(new Benchmark.Config(LIMIT, 2))
                .run(dataset(), List.of("spare 1", "spare 2", "spare 3"), Map.of("r", recording(seen)), METRICS);

        assertThat(seen.subList(0, 2)).containsExactly("spare 1", "spare 2");
        assertThat(seen.subList(2, seen.size())).containsExactlyInAnyOrder("one", "two", "three");
    }

    @Test
    void warmsUpOnTheFirstQueriesByIdWhenThereAreNoSpareQueries() {
        List<String> seen = new ArrayList<>();

        Benchmark.of(new Benchmark.Config(LIMIT, 2)).run(dataset(), Map.of("r", recording(seen)), METRICS);

        assertThat(seen.subList(0, 2)).containsExactly("one", "two");
        assertThat(seen).hasSize(5);
    }

    @Test
    void warmsUpEveryRetrieverBeforeMeasuringAny() {
        List<String> seen = new ArrayList<>();
        Map<String, Retriever> retrievers = new LinkedHashMap<>();
        retrievers.put("a", request -> {
            seen.add("a:" + request.query());
            return EMPTY;
        });
        retrievers.put("b", request -> {
            seen.add("b:" + request.query());
            return EMPTY;
        });

        Benchmark.of(new Benchmark.Config(LIMIT, 1)).run(dataset(), List.of("spare"), retrievers, METRICS);

        assertThat(seen.subList(0, 2)).containsExactly("a:spare", "b:spare");
    }
}
