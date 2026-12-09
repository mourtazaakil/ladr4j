/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class BenchmarkReportTest {

    private static final List<String> METRICS = List.of("nDCG@10", "Recall@100");

    private static BenchmarkReport report(String... retrievers) {
        return report(OptionalDouble.of(2048.0), retrievers);
    }

    private static BenchmarkReport report(OptionalDouble bytesRead, String... retrievers) {
        List<BenchmarkReport.Row> rows = List.of(retrievers).stream()
                .map(name -> new BenchmarkReport.Row(
                        name,
                        Map.of("nDCG@10", 0.5, "Recall@100", 0.75),
                        new BenchmarkReport.Latency(Duration.ofMillis(1), Duration.ofMillis(3)),
                        new BenchmarkReport.Latency(Duration.ofMillis(2), Duration.ofMillis(5)),
                        100.0,
                        bytesRead))
                .toList();
        return new BenchmarkReport("test", 10, 3, METRICS, rows);
    }

    private static List<String> csvCells(String line) {
        return List.of(line.split(",", -1));
    }

    private static List<String> markdownTableLines(BenchmarkReport report) {
        return report.toMarkdown().lines().filter(line -> line.startsWith("|")).toList();
    }

    private static List<String> markdownCells(String line) {
        return List.of(line.substring(1, line.length() - 1).split("\\|", -1)).stream()
                .map(String::strip)
                .toList();
    }

    @Test
    void csvHasAHeaderAndOneLinePerRowWithTheSameCellsAsMarkdown() {
        List<String> lines = report("A", "B").toCsv().lines().toList();
        List<String> table = markdownTableLines(report("A", "B"));

        assertThat(lines).hasSize(3);
        assertThat(csvCells(lines.get(0)))
                .containsExactly(
                        "Retriever",
                        "nDCG@10",
                        "Recall@100",
                        "search p50 (ms)",
                        "search p95 (ms)",
                        "p50 (ms)",
                        "p95 (ms)",
                        "Documents scored",
                        "Disk reads (KiB/query)");
        assertThat(csvCells(lines.get(1))).isEqualTo(markdownCells(table.get(2)));
        assertThat(csvCells(lines.get(2))).startsWith("B");
    }

    @Test
    void reportsSearchAndEndToEndLatencyInThatOrder() {
        List<String> cells = csvCells(report("A").toCsv().lines().toList().get(1));

        assertThat(cells.subList(3, 7)).containsExactly("1.00", "3.00", "2.00", "5.00");
        assertThat(cells.subList(7, 9)).containsExactly("100", "2.0");
    }

    @Test
    void unavailableDiskReadsShowTheSamePlaceholderInMarkdownAndCsv() {
        BenchmarkReport unavailable = report(OptionalDouble.empty(), "A");

        assertThat(csvCells(unavailable.toCsv().lines().toList().get(1))).endsWith("100", "n/a");
        assertThat(markdownCells(markdownTableLines(unavailable).get(2))).endsWith("100", "n/a");
    }

    @Test
    void markdownRowsAllHaveTheColumnsOfTheHeader() {
        List<String> lines = markdownTableLines(report("A", "B"));

        assertThat(lines).hasSize(4);
        for (String line : lines) {
            assertThat(markdownCells(line)).hasSameSizeAs(markdownCells(lines.get(0)));
        }
    }

    @Test
    void markdownEscapesPipesAndCsvQuotesCommasAndQuotes() {
        BenchmarkReport report = report("a|b", "Adaptive (seeds=20, width=16)", "Say \"hi\"");

        assertThat(report.toMarkdown()).contains("| a\\|b |");
        assertThat(report.toCsv())
                .contains("\"Adaptive (seeds=20, width=16)\",")
                .contains("\"Say \"\"hi\"\"\",");
    }

    @Test
    void usesADotWhateverTheDefaultLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            List<String> cells = csvCells(report("A").toCsv().lines().toList().get(1));
            assertThat(cells.subList(1, 3)).containsExactly("0.500", "0.750");
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void rejectsARowWhoseMetricsAreNotThoseOfTheReport() {
        var row = new BenchmarkReport.Row(
                "A",
                Map.of("nDCG@10", 0.5),
                new BenchmarkReport.Latency(Duration.ZERO, Duration.ZERO),
                new BenchmarkReport.Latency(Duration.ZERO, Duration.ZERO),
                1.0,
                OptionalDouble.empty());

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new BenchmarkReport("test", 1, 1, METRICS, List.of(row)))
                .withMessageContaining("A")
                .withMessageContaining("Recall@100");
    }

    @Test
    void latencyUsesTheNearestRankPercentiles() {
        long[] nanos = new long[100];
        for (int i = 0; i < nanos.length; i++) {
            nanos[i] = 100L - i;
        }

        BenchmarkReport.Latency latency = BenchmarkReport.Latency.of(nanos);

        assertThat(latency.median()).isEqualTo(Duration.ofNanos(50));
        assertThat(latency.tail()).isEqualTo(Duration.ofNanos(95));
    }
}
