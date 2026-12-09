/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IndexingReportTest {

    private static final long MEBIBYTE = 1024L * 1024L;

    @TempDir
    Path directory;

    @Test
    void rendersAFixedReportAsMarkdown() {
        ResourceUsage indexing =
                new ResourceUsage(Duration.ofSeconds(10), Duration.ofSeconds(30), 64 * MEBIBYTE, MEBIBYTE);
        ResourceUsage merge = new ResourceUsage(Duration.ofSeconds(2), Duration.ofSeconds(3), 0, 2 * MEBIBYTE);
        IndexingReport report = new IndexingReport(
                1000,
                indexing,
                Duration.ofSeconds(8),
                1000,
                List.of(new IndexingReport.Phase("Merge", merge)),
                5 * MEBIBYTE);

        assertThat(report.toMarkdown()).isEqualTo("""
                        Index build: 1000 documents

                        | Build | Value |
                        | --- | ---: |
                        | Indexing wall time | 10.0 s |
                        | Indexing CPU time | 30.0 s |
                        | Encoding time | 8.0 s |
                        | Vectors computed | 1000 |
                        | Peak heap | 64.0 MiB |
                        | Bytes written | 1.0 MiB |
                        | Merge wall time | 2.0 s |
                        | Merge CPU time | 3.0 s |
                        | Merge bytes written | 2.0 MiB |
                        | Index size on disk | 5.0 MiB |
                        """);
    }

    @Test
    void rendersUnavailableBytesWrittenAsNotAvailable() {
        ResourceUsage indexing =
                new ResourceUsage(Duration.ofSeconds(1), Duration.ofSeconds(1), MEBIBYTE, ResourceUsage.UNAVAILABLE);
        IndexingReport report = new IndexingReport(1, indexing, Duration.ZERO, 0, List.of(), 0);

        assertThat(indexing.bytesWritten()).isEqualTo(ResourceUsage.UNAVAILABLE);
        assertThat(report.toMarkdown()).contains("| Bytes written | n/a |");
    }

    @Test
    void sumsTheFilesUnderADirectory() throws IOException {
        Files.write(directory.resolve("a"), new byte[10]);
        Files.createDirectory(directory.resolve("sub"));
        Files.write(directory.resolve("sub").resolve("b"), new byte[5]);

        assertThat(IndexingReport.sizeOnDisk(directory)).isEqualTo(15);
        assertThat(IndexingReport.sizeOnDisk(directory.resolve("missing"))).isZero();
    }

    @Test
    void metersAPhaseWithoutNegativeValues() {
        ResourceMeter meter = ResourceMeter.start();
        ResourceUsage usage = meter.stop();

        assertThat(usage.wallTime()).isGreaterThanOrEqualTo(Duration.ZERO);
        assertThat(usage.cpuTime()).isGreaterThanOrEqualTo(Duration.ZERO);
        assertThat(usage.peakHeapBytes()).isPositive();
        assertThat(usage.bytesWritten()).isGreaterThanOrEqualTo(ResourceUsage.UNAVAILABLE);
    }
}
