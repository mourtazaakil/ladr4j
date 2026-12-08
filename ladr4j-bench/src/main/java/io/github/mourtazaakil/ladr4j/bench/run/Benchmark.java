/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.metric.Metric;
import io.github.mourtazaakil.ladr4j.core.Request;
import io.github.mourtazaakil.ladr4j.core.Response;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Runs retrievers over every query of a dataset, one query at a time, and measures their quality, latency and cost.
 *
 * <p>Each retriever first answers a few warm-up queries, which are not measured, so that the JIT compiler and the page
 * cache are in the same state for every retriever.
 */
public final class Benchmark {

    private static final double MEDIAN = 0.50;
    private static final double TAIL = 0.95;

    private final Config config;

    private Benchmark(Config config) {
        this.config = config;
    }

    /**
     * Creates a benchmark.
     *
     * @param config the configuration
     * @return the benchmark
     */
    public static Benchmark of(Config config) {
        return new Benchmark(Objects.requireNonNull(config, "config"));
    }

    /**
     * Runs retrievers over a dataset whose corpus they search.
     *
     * @param dataset the dataset: its queries and relevance judgments
     * @param retrievers the retrievers to compare, by name, in report order
     * @param metrics the quality metrics to compute
     * @return the report
     */
    public BenchmarkReport run(BeirDataset dataset, Map<String, Retriever> retrievers, List<Metric> metrics) {
        // Every retriever is warmed up before any is measured: they share the JIT-compiled code of Lucene and the
        // page cache, so measuring one while the others are still cold would favor the last ones.
        retrievers.values().forEach(retriever -> warmUp(retriever, dataset));
        List<BenchmarkReport.Row> rows = new ArrayList<>(retrievers.size());
        retrievers.forEach((name, retriever) -> rows.add(measure(name, retriever, dataset, metrics)));
        return new BenchmarkReport(
                dataset.name(), dataset.corpus().size(), dataset.queries().size(), metricNames(metrics), rows);
    }

    private void warmUp(Retriever retriever, BeirDataset dataset) {
        dataset.queries().values().stream()
                .limit(config.warmupQueries())
                .forEach(query -> retriever.retrieve(Request.of(query, config.limit())));
    }

    private BenchmarkReport.Row measure(String name, Retriever retriever, BeirDataset dataset, List<Metric> metrics) {
        List<Map.Entry<String, String>> queries = List.copyOf(dataset.queries().entrySet());

        Map<String, List<String>> rankings = new HashMap<>();
        long[] nanos = new long[queries.size()];
        long[] searchNanos = new long[queries.size()];
        long scored = 0;
        for (int index = 0; index < queries.size(); index++) {
            Map.Entry<String, String> query = queries.get(index);
            Response response = retriever.retrieve(Request.of(query.getValue(), config.limit()));
            nanos[index] = response.statistics().duration().toNanos();
            searchNanos[index] = response.statistics().searchDuration().toNanos();
            scored += response.statistics().scored();
            rankings.put(
                    query.getKey(),
                    response.hits().stream().map(hit -> hit.document().id()).toList());
        }

        Map<String, Double> quality = new LinkedHashMap<>();
        for (Metric metric : metrics) {
            quality.put(metric.name(), dataset.qrels().mean(metric, rankings));
        }
        return new BenchmarkReport.Row(
                name, quality, latency(searchNanos), latency(nanos), (double) scored / queries.size());
    }

    private static BenchmarkReport.Latency latency(long[] nanos) {
        Arrays.sort(nanos);
        return new BenchmarkReport.Latency(
                Duration.ofNanos(percentile(nanos, MEDIAN)), Duration.ofNanos(percentile(nanos, TAIL)));
    }

    private static List<String> metricNames(List<Metric> metrics) {
        return metrics.stream().map(Metric::name).toList();
    }

    // Nearest-rank percentile of sorted values.
    private static long percentile(long[] sorted, double fraction) {
        int rank = (int) Math.ceil(fraction * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }

    /**
     * The configuration of a {@link Benchmark}.
     *
     * @param limit the number of hits requested per query; at least the largest cutoff of the metrics
     * @param warmupQueries the number of queries each retriever answers before any retriever is measured
     */
    public record Config(int limit, int warmupQueries) {

        /** Default {@link #limit()}: enough for recall at 100, the usual BEIR cutoff. */
        public static final int DEFAULT_LIMIT = 100;

        /** Default {@link #warmupQueries()}. */
        public static final int DEFAULT_WARMUP_QUERIES = 100;

        /**
         * Creates a configuration.
         *
         * @throws IllegalArgumentException if {@code limit} is not strictly positive or {@code warmupQueries} is negative
         */
        public Config {
            if (limit <= 0) {
                throw new IllegalArgumentException("limit must be positive, but was " + limit);
            }
            if (warmupQueries < 0) {
                throw new IllegalArgumentException("warmupQueries must not be negative, but was " + warmupQueries);
            }
        }

        /**
         * Returns the default configuration: {@value #DEFAULT_LIMIT} hits per query and
         * {@value #DEFAULT_WARMUP_QUERIES} warm-up queries.
         *
         * @return the configuration
         */
        public static Config defaults() {
            return new Config(DEFAULT_LIMIT, DEFAULT_WARMUP_QUERIES);
        }
    }
}
