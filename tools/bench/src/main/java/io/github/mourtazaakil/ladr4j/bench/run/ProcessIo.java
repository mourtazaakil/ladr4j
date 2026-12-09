/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalLong;

/**
 * Reads the I/O counters of the current process from {@code /proc/self/io}, which only Linux provides.
 *
 * <p>The counters only grow. A caller reads one before and after what it measures, and keeps the difference. Where the
 * file is missing or unreadable, or does not hold the counter, the methods return an empty value instead of failing:
 * a benchmark must run on any platform, only without these columns.
 */
final class ProcessIo {

    private static final Path PROCESS_IO = Path.of("/proc/self/io");
    private static final String READ_BYTES_PREFIX = "read_bytes:";
    private static final String WRITE_BYTES_PREFIX = "write_bytes:";

    private ProcessIo() {}

    /**
     * Returns the bytes the process caused to be fetched from the storage layer ({@code read_bytes}).
     *
     * <p>That is what missed the page cache, including the misses of memory-mapped files, which a read through a
     * channel or a stream would not tell apart from the hits.
     *
     * @return the counter, or empty if it cannot be read
     */
    static OptionalLong readBytes() {
        return counter(READ_BYTES_PREFIX);
    }

    /**
     * Returns the bytes the process asked the kernel to write ({@code write_bytes}), whether or not they reached the
     * disk.
     *
     * @return the counter, or empty if it cannot be read
     */
    static OptionalLong writeBytes() {
        return counter(WRITE_BYTES_PREFIX);
    }

    private static OptionalLong counter(String prefix) {
        try {
            for (String line : Files.readAllLines(PROCESS_IO)) {
                if (line.startsWith(prefix)) {
                    return OptionalLong.of(
                            Long.parseLong(line.substring(prefix.length()).trim()));
                }
            }
        } catch (IOException | NumberFormatException e) {
            return OptionalLong.empty();
        }
        return OptionalLong.empty();
    }
}
