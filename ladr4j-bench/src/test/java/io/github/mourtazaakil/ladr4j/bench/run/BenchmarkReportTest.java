/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BenchmarkReportTest {

    private static BenchmarkReport report(String... retrievers) {
        List<BenchmarkReport.Row> rows = List.of(retrievers).stream()
                .map(name -> new BenchmarkReport.Row(
                        name,
                        Map.of("nDCG@10", 0.5, "Recall@100", 0.75),
                        new BenchmarkReport.Latency(Duration.ofMillis(1), Duration.ofMillis(3)),
                        new BenchmarkReport.Latency(Duration.ofMillis(2), Duration.ofMillis(5)),
                        100.0))
                .toList();
        return new BenchmarkReport("test", 10, 3, List.of("nDCG@10", "Recall@100"), rows);
    }

    @Test
    void csvHasAHeaderAndOneLinePerRow() {
        List<String> lines = report("A", "B").toCsv().lines().toList();

        assertThat(lines).hasSize(3);
        assertThat(lines.get(0))
                .startsWith("retriever,")
                .contains("nDCG@10", "Recall@100", "search p50 ms", "search p95 ms", ",p50 ms,", "p95 ms", "scored");
        assertThat(lines.get(1)).startsWith("A,");
        assertThat(lines.get(2)).startsWith("B,");
        for (String line : lines) {
            assertThat(line.split(",", -1)).hasSameSizeAs(lines.get(0).split(",", -1));
        }
    }

    @Test
    void csvReportsSearchAndEndToEndLatencyInThatOrder() {
        String row = report("A").toCsv().lines().toList().get(1);

        assertThat(row).endsWith(",1.000,3.000,2.000,5.000,100.0");
    }

    @Test
    void markdownHasBothLatenciesAndAlignedColumns() {
        List<String> lines = report("A")
                .toMarkdown()
                .lines()
                .filter(line -> line.startsWith("|"))
                .toList();

        assertThat(lines.get(0)).contains("| search p50 (ms) | search p95 (ms) | p50 (ms) | p95 (ms) |");
        assertThat(lines.get(2)).contains("| 1.00 | 3.00 | 2.00 | 5.00 |");
        for (String line : lines) {
            assertThat(line.split("\\|", -1)).hasSameSizeAs(lines.get(0).split("\\|", -1));
        }
    }

    @Test
    void csvQuotesFieldsThatContainACommaOrAQuote() {
        String csv = report("Adaptive (seeds=20, width=16)", "Say \"hi\"").toCsv();

        assertThat(csv).contains("\"Adaptive (seeds=20, width=16)\",").contains("\"Say \"\"hi\"\"\",");
    }

    @Test
    void csvUsesADotWhateverTheDefaultLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            String row = report("A").toCsv().lines().toList().get(1);
            assertThat(row).startsWith("A,0.5").doesNotContain(";");
            assertThat(row.split(",", -1)).hasSize(8);
        } finally {
            Locale.setDefault(previous);
        }
    }
}
