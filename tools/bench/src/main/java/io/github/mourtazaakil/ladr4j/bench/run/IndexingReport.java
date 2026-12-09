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
import java.util.ArrayList;
import java.util.List;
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
     * @throws UncheckedIOException if the directory cannot be read
     */
    public static long sizeOnDisk(Path directory) {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile)
                    .mapToLong(IndexingReport::size)
                    .sum();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot size " + directory, e);
        }
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot size " + file, e);
        }
    }

    /**
     * Renders the report as a Markdown table, one row per measure.
     *
     * @return the Markdown text
     */
    public String toMarkdown() {
        var rows = new ArrayList<List<String>>();
        rows.add(row("indexing.wallTime", Formats.seconds(indexing.wallTime())));
        rows.add(row("indexing.cpuTime", Formats.seconds(indexing.cpuTime())));
        rows.add(row("indexing.encodingTime", Formats.seconds(encodingTime)));
        rows.add(row("indexing.vectors", Long.toString(vectorsComputed)));
        rows.add(row("indexing.peakHeap", Formats.mebibytes(indexing.peakHeapBytes())));
        rows.add(row("indexing.written", Formats.mebibytes(indexing.bytesWritten())));
        for (Phase phase : phases) {
            var usage = phase.usage();
            rows.add(List.of(
                    Messages.format("indexing.phase.wallTime", phase.name()), Formats.seconds(usage.wallTime())));
            rows.add(
                    List.of(Messages.format("indexing.phase.cpuTime", phase.name()), Formats.seconds(usage.cpuTime())));
            rows.add(List.of(
                    Messages.format("indexing.phase.written", phase.name()), Formats.mebibytes(usage.bytesWritten())));
        }
        rows.add(row("indexing.indexSize", Formats.mebibytes(indexBytes)));
        return Markdown.titled(
                Messages.format("indexing.title", documents),
                List.of(Messages.get("indexing.measure"), Messages.get("indexing.value")),
                rows);
    }

    private static List<String> row(String labelKey, String value) {
        return List.of(Messages.get(labelKey), value);
    }
}
