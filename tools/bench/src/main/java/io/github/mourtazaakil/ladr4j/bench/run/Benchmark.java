/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.beir.Qrels;
import io.github.mourtazaakil.ladr4j.bench.metric.Metric;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.stream.Collectors;

/**
 * Runs retrievers over every query of a dataset, one query at a time, and measures their quality, latency and cost.
 *
 * <p>Every retriever answers a few warm-up queries before any is measured, so that the JIT compiler is in the same state
 * for all and measuring one never favors the others still cold. The warm-up queries should not be measured ones: the
 * pages they read would be in the page cache when the same queries are measured, which hides the cost of reading an
 * index that does not fit in memory. {@link #run(BeirDataset, List, Map, List)} takes queries kept apart for that
 * purpose.
 *
 * <p>The retrievers also share the page cache, which is a bias when memory is limited: what one retriever read is then
 * evicted, or kept, to the benefit or the cost of the next. To compare methods on a machine whose memory is smaller
 * than the index, run one method per JVM, each with its own page cache.
 */
public final class Benchmark {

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
     * Runs retrievers over a dataset whose corpus they search, warming them up on the first queries of the dataset by
     * id. Those are measured too; use {@link #run(BeirDataset, List, Map, List)} to warm up on other queries.
     *
     * @param dataset the dataset: its queries and relevance judgments
     * @param retrievers the retrievers to compare, by name, in report order
     * @param metrics the quality metrics to compute
     * @return the report
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if {@code metrics} is empty or a metric has a cutoff above the configured limit
     */
    public BenchmarkReport run(BeirDataset dataset, Map<String, Retriever> retrievers, List<Metric> metrics) {
        return run(dataset, List.of(), retrievers, metrics);
    }

    /**
     * Runs retrievers over a dataset whose corpus they search.
     *
     * @param dataset the dataset: its queries and relevance judgments
     * @param spareQueries the texts of queries to warm up on, see {@link BeirDataset#spareQueries(BeirDataset)}; if
     *     there are none, the first queries of the dataset by id are used
     * @param retrievers the retrievers to compare, by name, in report order
     * @param metrics the quality metrics to compute
     * @return the report
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if {@code metrics} is empty or a metric has a cutoff above the configured limit
     */
    public BenchmarkReport run(
            BeirDataset dataset, List<String> spareQueries, Map<String, Retriever> retrievers, List<Metric> metrics) {
        Objects.requireNonNull(dataset, "dataset");
        Objects.requireNonNull(spareQueries, "spareQueries");
        Objects.requireNonNull(retrievers, "retrievers");
        requireMeasurable(Objects.requireNonNull(metrics, "metrics"));
        var warmUp = (spareQueries.isEmpty() ? dataset.queries().values() : spareQueries)
                .stream().limit(config.warmupQueries()).toList();
        retrievers.values().forEach(retriever -> warmUp(retriever, warmUp));
        var rows = new ArrayList<BenchmarkReport.Row>(retrievers.size());
        retrievers.forEach((name, retriever) -> rows.add(measure(name, retriever, dataset, metrics)));
        return new BenchmarkReport(
                dataset.name(),
                dataset.corpus().size(),
                dataset.queries().size(),
                metrics.stream().map(Metric::name).toList(),
                rows);
    }

    private void requireMeasurable(List<Metric> metrics) {
        if (metrics.isEmpty()) {
            throw new IllegalArgumentException("metrics must not be empty");
        }
        for (var metric : metrics) {
            if (metric.k() > config.limit()) {
                throw new IllegalArgumentException("metric " + metric.name() + " needs limit >= " + metric.k()
                        + ", but limit is " + config.limit());
            }
        }
    }

    private void warmUp(Retriever retriever, List<String> queries) {
        queries.forEach(query -> retriever.retrieve(Request.of(query, config.limit())));
    }

    private BenchmarkReport.Row measure(String name, Retriever retriever, BeirDataset dataset, List<Metric> metrics) {
        var queries = dataset.queries();
        var rankings = new HashMap<String, List<String>>();
        long[] nanos = new long[queries.size()];
        long[] searchNanos = new long[queries.size()];
        long scored = 0;
        int index = 0;
        var readBefore = ProcessIo.readBytes();
        for (var query : queries.entrySet()) {
            var response = retriever.retrieve(Request.of(query.getValue(), config.limit()));
            var statistics = response.statistics();
            nanos[index] = statistics.duration().toNanos();
            searchNanos[index++] = statistics.searchDuration().toNanos();
            scored += statistics.scored();
            rankings.put(
                    query.getKey(),
                    response.hits().stream().map(hit -> hit.document().id()).toList());
        }
        var readAfter = ProcessIo.readBytes();
        return new BenchmarkReport.Row(
                name,
                quality(dataset.qrels(), metrics, rankings),
                BenchmarkReport.Latency.of(searchNanos),
                BenchmarkReport.Latency.of(nanos),
                (double) scored / queries.size(),
                diskReadsPerQuery(readBefore, readAfter, queries.size()));
    }

    private static Map<String, Double> quality(Qrels qrels, List<Metric> metrics, Map<String, List<String>> rankings) {
        return metrics.stream().collect(Collectors.toMap(Metric::name, metric -> qrels.mean(metric, rankings)));
    }

    private static OptionalDouble diskReadsPerQuery(OptionalLong before, OptionalLong after, int queries) {
        return before.isPresent() && after.isPresent()
                ? OptionalDouble.of((double) (after.getAsLong() - before.getAsLong()) / queries)
                : OptionalDouble.empty();
    }

    /**
     * The configuration of a {@link Benchmark}.
     *
     * @param limit the number of hits requested per query; at least the largest cutoff of the metrics, which
     *     {@code run} checks
     * @param warmupQueries the most queries each retriever answers before any retriever is measured; a longer warm-up
     *     brings the page cache to a steady state when the index does not fit in memory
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
