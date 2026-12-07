/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The results of a {@link Benchmark}: one row per retriever.
 *
 * @param dataset the name of the dataset
 * @param documents the number of documents in the corpus
 * @param queries the number of queries evaluated
 * @param metrics the names of the quality metrics, in column order
 * @param rows the results, one per retriever
 */
public record BenchmarkReport(String dataset, int documents, int queries, List<String> metrics, List<Row> rows) {

    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;
    private static final String CELL_SEPARATOR = " | ";
    private static final String LINE_START = "| ";
    private static final String LINE_END = " |\n";
    private static final String HEADER_RETRIEVER = "Retriever";
    private static final String HEADER_MEDIAN = "p50 (ms)";
    private static final String HEADER_TAIL = "p95 (ms)";
    private static final String HEADER_SCORED = "Documents scored";
    private static final String RULE = "---";
    private static final String QUALITY_FORMAT = "%.3f";
    private static final String LATENCY_FORMAT = "%.2f";
    private static final String COUNT_FORMAT = "%.0f";
    private static final String CSV_SEPARATOR = ",";
    private static final String CSV_LINE_END = "\n";
    private static final String CSV_QUOTE = "\"";
    private static final String CSV_ESCAPED_QUOTE = "\"\"";
    private static final String CSV_HEADER_MEDIAN = "p50 ms";
    private static final String CSV_HEADER_TAIL = "p95 ms";
    private static final String CSV_HEADER_SCORED = "documents scored";
    private static final String CSV_QUALITY_FORMAT = "%.4f";
    private static final String CSV_LATENCY_FORMAT = "%.3f";
    private static final String CSV_COUNT_FORMAT = "%.1f";
    private static final String CSV_SPECIAL_CHARACTERS = ",\"\r\n";

    /**
     * Creates a report.
     *
     * @throws NullPointerException if an argument is {@code null}
     */
    public BenchmarkReport {
        metrics = List.copyOf(metrics);
        rows = List.copyOf(rows);
    }

    /**
     * The results of one retriever.
     *
     * @param retriever the name of the retriever
     * @param quality the mean value of each metric over all queries, by metric name
     * @param medianLatency the median time to answer a query
     * @param tailLatency the 95th percentile of the time to answer a query
     * @param meanScored the mean number of documents whose vector was compared to the query vector
     */
    public record Row(
            String retriever,
            Map<String, Double> quality,
            Duration medianLatency,
            Duration tailLatency,
            double meanScored) {

        /**
         * Creates a row.
         *
         * @throws NullPointerException if an argument is {@code null}
         */
        public Row {
            quality = Map.copyOf(quality);
        }
    }

    /**
     * Renders the report as a Markdown table.
     *
     * @return the Markdown text
     */
    public String toMarkdown() {
        StringBuilder text = new StringBuilder(
                String.format(Locale.ROOT, "%s: %d documents, %d queries%n%n", dataset, documents, queries));
        text.append(LINE_START).append(HEADER_RETRIEVER);
        metrics.forEach(metric -> text.append(CELL_SEPARATOR).append(metric));
        text.append(CELL_SEPARATOR).append(HEADER_MEDIAN).append(CELL_SEPARATOR).append(HEADER_TAIL);
        text.append(CELL_SEPARATOR).append(HEADER_SCORED).append(LINE_END);
        text.append(LINE_START).append(RULE);
        for (int column = 0; column < metrics.size() + 3; column++) {
            text.append(CELL_SEPARATOR).append(RULE);
        }
        text.append(LINE_END);
        for (Row row : rows) {
            text.append(LINE_START).append(row.retriever());
            for (String metric : metrics) {
                text.append(CELL_SEPARATOR)
                        .append(format(QUALITY_FORMAT, row.quality().getOrDefault(metric, 0.0)));
            }
            text.append(CELL_SEPARATOR).append(format(LATENCY_FORMAT, milliseconds(row.medianLatency())));
            text.append(CELL_SEPARATOR).append(format(LATENCY_FORMAT, milliseconds(row.tailLatency())));
            text.append(CELL_SEPARATOR)
                    .append(format(COUNT_FORMAT, row.meanScored()))
                    .append(LINE_END);
        }
        return text.toString();
    }

    /**
     * Renders the report as comma-separated values, to plot quality against latency in a spreadsheet or a script.
     *
     * <p>The first line is the header: {@code retriever}, one column per metric, {@code p50 ms}, {@code p95 ms} and
     * {@code documents scored}. Each following line is a row, ended by {@code \n}. Numbers use a dot as decimal separator
     * whatever the default locale. A field that contains a comma, a quote or a line break is quoted, with its quotes
     * doubled, as in RFC 4180.
     *
     * @return the CSV text
     */
    public String toCsv() {
        List<String> header = new ArrayList<>();
        header.add(HEADER_RETRIEVER.toLowerCase(Locale.ROOT));
        header.addAll(metrics);
        header.addAll(List.of(CSV_HEADER_MEDIAN, CSV_HEADER_TAIL, CSV_HEADER_SCORED));
        StringBuilder text = new StringBuilder(csvLine(header));
        for (Row row : rows) {
            List<String> fields = new ArrayList<>();
            fields.add(row.retriever());
            for (String metric : metrics) {
                fields.add(format(CSV_QUALITY_FORMAT, row.quality().getOrDefault(metric, 0.0)));
            }
            fields.add(format(CSV_LATENCY_FORMAT, milliseconds(row.medianLatency())));
            fields.add(format(CSV_LATENCY_FORMAT, milliseconds(row.tailLatency())));
            fields.add(format(CSV_COUNT_FORMAT, row.meanScored()));
            text.append(csvLine(fields));
        }
        return text.toString();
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

    private static double milliseconds(Duration duration) {
        return duration.toNanos() / NANOS_PER_MILLISECOND;
    }

    private static String format(String pattern, double value) {
        return String.format(Locale.ROOT, pattern, value);
    }
}
