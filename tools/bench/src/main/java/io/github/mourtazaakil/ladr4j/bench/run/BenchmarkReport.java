/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

/**
 * The results of a {@link Benchmark}: one row per retriever.
 *
 * @param dataset the name of the dataset
 * @param documents the number of documents in the corpus
 * @param queries the number of queries evaluated
 * @param metrics the names of the quality metrics, in column order
 * @param rows the results, one per retriever, each with a value for every metric
 */
public record BenchmarkReport(String dataset, int documents, int queries, List<String> metrics, List<Row> rows) {

    private static final String QUALITY_FORMAT = "%.3f";
    private static final String LATENCY_FORMAT = "%.2f";
    private static final String SCORED_FORMAT = "%.0f";
    private static final String DISK_READS_FORMAT = "%.1f";
    private static final double BYTES_PER_KIBIBYTE = 1024.0;
    private static final List<String> MEASURE_HEADERS =
            List.of("searchMedian", "searchTail", "median", "tail", "scored", "diskReads");
    private static final String CSV_SEPARATOR = ",";
    private static final String CSV_LINE_END = "\n";
    private static final String CSV_QUOTE = "\"";
    private static final String CSV_ESCAPED_QUOTE = "\"\"";
    private static final String CSV_SPECIAL_CHARACTERS = ",\"\r\n";

    /**
     * Creates a report.
     *
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if the quality of a row does not have exactly the values of the metrics
     */
    public BenchmarkReport {
        Objects.requireNonNull(dataset, "dataset");
        metrics = List.copyOf(metrics);
        rows = List.copyOf(rows);
        for (var row : rows) {
            requireQualityOf(row, metrics);
        }
    }

    private static void requireQualityOf(Row row, List<String> metrics) {
        metrics.stream()
                .filter(metric -> !row.quality().containsKey(metric))
                .findFirst()
                .ifPresent(metric -> {
                    throw new IllegalArgumentException(
                            "retriever " + row.retriever() + " has no value for metric " + metric);
                });
        if (row.quality().size() != metrics.size()) {
            throw new IllegalArgumentException(
                    "retriever " + row.retriever() + " has values for metrics outside " + metrics);
        }
    }

    /**
     * The results of one retriever.
     *
     * @param retriever the name of the retriever
     * @param quality the mean value of each metric over all queries, by metric name
     * @param searchLatency the time to find and rank the hits of a query, before the stored documents of the hits are
     *     loaded
     * @param latency the time to answer a query, loading the stored documents of the hits included
     * @param meanScored the mean number of documents whose vector was compared to the query vector
     * @param bytesReadPerQuery the mean number of bytes the process read from storage per measured query, that is, the
     *     page-cache misses, memory-mapped files included; empty where the platform does not report it
     */
    public record Row(
            String retriever,
            Map<String, Double> quality,
            Latency searchLatency,
            Latency latency,
            double meanScored,
            OptionalDouble bytesReadPerQuery) {

        /**
         * Creates a row.
         *
         * @throws NullPointerException if an argument is {@code null}
         */
        public Row {
            Objects.requireNonNull(retriever, "retriever");
            quality = Map.copyOf(quality);
            Objects.requireNonNull(searchLatency, "searchLatency");
            Objects.requireNonNull(latency, "latency");
            Objects.requireNonNull(bytesReadPerQuery, "bytesReadPerQuery");
        }
    }

    /**
     * The distribution of the time to answer a query.
     *
     * @param median the median
     * @param tail the 95th percentile
     */
    public record Latency(Duration median, Duration tail) {

        private static final double MEDIAN = 0.50;
        private static final double TAIL = 0.95;

        /**
         * Creates a latency.
         *
         * @throws NullPointerException if an argument is {@code null}
         */
        public Latency {
            Objects.requireNonNull(median, "median");
            Objects.requireNonNull(tail, "tail");
        }

        /** Measures the nearest-rank percentiles of the durations in nanoseconds, which this sorts in place. */
        static Latency of(long[] nanos) {
            Arrays.sort(nanos);
            return new Latency(Duration.ofNanos(percentile(nanos, MEDIAN)), Duration.ofNanos(percentile(nanos, TAIL)));
        }

        private static long percentile(long[] sorted, double fraction) {
            int rank = (int) Math.ceil(fraction * sorted.length);
            return sorted[Math.max(0, rank - 1)];
        }
    }

    /**
     * Renders the report as a Markdown table, a pipe in a name being escaped.
     *
     * @return the Markdown text
     */
    public String toMarkdown() {
        return Markdown.titled(
                Messages.format("benchmark.title", dataset, documents, queries),
                header(),
                rows.stream().map(this::cells).toList());
    }

    /**
     * Renders the report as comma-separated values, to plot quality against latency in a spreadsheet or a script.
     *
     * <p>The lines and the cells are those of {@link #toMarkdown()}, each line ended by {@code \n}, the cell of an
     * unavailable measure holding a placeholder. A field with a comma, a quote or a line break is quoted as in RFC 4180.
     *
     * @return the CSV text
     */
    public String toCsv() {
        var text = new StringBuilder(csvLine(header()));
        rows.forEach(row -> text.append(csvLine(cells(row))));
        return text.toString();
    }

    private List<String> header() {
        var header = new ArrayList<String>();
        header.add(Messages.get("benchmark.retriever"));
        header.addAll(metrics);
        MEASURE_HEADERS.forEach(measure -> header.add(Messages.get("benchmark." + measure)));
        return header;
    }

    private List<String> cells(Row row) {
        var cells = new ArrayList<String>();
        cells.add(row.retriever());
        metrics.forEach(metric -> cells.add(
                format(QUALITY_FORMAT, Objects.requireNonNull(row.quality().get(metric)))));
        for (var latency : List.of(row.searchLatency(), row.latency())) {
            cells.add(format(LATENCY_FORMAT, Formats.milliseconds(latency.median())));
            cells.add(format(LATENCY_FORMAT, Formats.milliseconds(latency.tail())));
        }
        cells.add(format(SCORED_FORMAT, row.meanScored()));
        cells.add(
                row.bytesReadPerQuery().isPresent()
                        ? format(DISK_READS_FORMAT, row.bytesReadPerQuery().getAsDouble() / BYTES_PER_KIBIBYTE)
                        : Messages.get("unavailable"));
        return cells;
    }

    private static String csvLine(List<String> fields) {
        return fields.stream()
                .map(BenchmarkReport::csvField)
                .collect(Collectors.joining(CSV_SEPARATOR, "", CSV_LINE_END));
    }

    private static String csvField(String field) {
        boolean special = field.chars().anyMatch(character -> CSV_SPECIAL_CHARACTERS.indexOf(character) >= 0);
        return special ? CSV_QUOTE + field.replace(CSV_QUOTE, CSV_ESCAPED_QUOTE) + CSV_QUOTE : field;
    }

    private static String format(String pattern, double value) {
        return String.format(Locale.ROOT, pattern, value);
    }
}
