/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * What it cost to build an index: the resources of the indexing phase, the time spent encoding, the named phases that
 * follow it (such as a merge) and the size of the index on disk.
 *
 * @param documents the number of documents indexed
 * @param indexing the resources consumed by indexing, encoding included
 * @param encodingTime the time spent computing vectors during indexing, summed over threads, so it can exceed the
 *     wall-clock time of indexing; zero when every vector came from the cache
 * @param vectorsComputed the number of vectors computed (not served from the cache) during indexing
 * @param phases the later phases, in order; empty when there are none
 * @param indexBytes the size of the index on disk in bytes
 */
public record IndexingReport(
        int documents,
        ResourceUsage indexing,
        Duration encodingTime,
        long vectorsComputed,
        List<Phase> phases,
        long indexBytes) {

    private static final String CELL_SEPARATOR = " | ";
    private static final String LINE_START = "| ";
    private static final String LINE_END = " |\n";
    private static final String RULE_ROW = "| --- | ---: |\n";
    private static final String HEADER_ROW = "| Build | Value |\n";
    private static final String LABEL_WALL_TIME = "Indexing wall time";
    private static final String LABEL_CPU_TIME = "Indexing CPU time";
    private static final String LABEL_ENCODING_TIME = "Encoding time";
    private static final String LABEL_VECTORS = "Vectors computed";
    private static final String LABEL_PEAK_HEAP = "Peak heap";
    private static final String LABEL_WRITTEN = "Bytes written";
    private static final String LABEL_INDEX_SIZE = "Index size on disk";
    private static final String PHASE_WALL_SUFFIX = " wall time";
    private static final String PHASE_CPU_SUFFIX = " CPU time";
    private static final String PHASE_WRITTEN_SUFFIX = " bytes written";

    /**
     * A named phase of the build after indexing, such as a merge.
     *
     * @param name the name of the phase, as shown in the report
     * @param usage the resources the phase consumed
     */
    public record Phase(String name, ResourceUsage usage) {

        /**
         * Creates a phase.
         *
         * @throws NullPointerException if an argument is {@code null}
         */
        public Phase {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(usage, "usage");
        }
    }

    /**
     * Creates a report.
     *
     * @throws NullPointerException if an argument is {@code null}
     */
    public IndexingReport {
        Objects.requireNonNull(indexing, "indexing");
        Objects.requireNonNull(encodingTime, "encodingTime");
        phases = List.copyOf(phases);
    }

    /**
     * Returns the total size of the regular files under a directory.
     *
     * @param directory the directory, for example the directory of a corpus
     * @return the sum of the file sizes in bytes, zero when the directory does not exist
     * @throws java.io.UncheckedIOException if the directory cannot be read
     */
    public static long sizeOnDisk(Path directory) {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile)
                    .mapToLong(file -> {
                        try {
                            return Files.size(file);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .sum();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Renders the report as a Markdown table, one row per measure.
     *
     * @return the Markdown text
     */
    public String toMarkdown() {
        StringBuilder text = new StringBuilder(String.format(Locale.ROOT, "Index build: %d documents%n%n", documents));
        text.append(HEADER_ROW).append(RULE_ROW);
        row(text, LABEL_WALL_TIME, ResourceUsage.seconds(indexing.wallTime()));
        row(text, LABEL_CPU_TIME, ResourceUsage.seconds(indexing.cpuTime()));
        row(text, LABEL_ENCODING_TIME, ResourceUsage.seconds(encodingTime));
        row(text, LABEL_VECTORS, Long.toString(vectorsComputed));
        row(text, LABEL_PEAK_HEAP, ResourceUsage.mebibytes(indexing.peakHeapBytes()));
        row(text, LABEL_WRITTEN, ResourceUsage.mebibytes(indexing.bytesWritten()));
        for (Phase phase : phases) {
            row(
                    text,
                    phase.name() + PHASE_WALL_SUFFIX,
                    ResourceUsage.seconds(phase.usage().wallTime()));
            row(
                    text,
                    phase.name() + PHASE_CPU_SUFFIX,
                    ResourceUsage.seconds(phase.usage().cpuTime()));
            row(
                    text,
                    phase.name() + PHASE_WRITTEN_SUFFIX,
                    ResourceUsage.mebibytes(phase.usage().bytesWritten()));
        }
        row(text, LABEL_INDEX_SIZE, ResourceUsage.mebibytes(indexBytes));
        return text.toString();
    }

    private static void row(StringBuilder text, String label, String value) {
        text.append(LINE_START)
                .append(label)
                .append(CELL_SEPARATOR)
                .append(value)
                .append(LINE_END);
    }
}
