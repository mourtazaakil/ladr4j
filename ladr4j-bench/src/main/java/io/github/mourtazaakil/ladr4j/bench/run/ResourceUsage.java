/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * The resources a phase consumed, as measured by a {@link ResourceMeter}.
 *
 * @param wallTime the elapsed wall-clock time
 * @param cpuTime the CPU time of the whole process (all threads, including the garbage collector and the JIT
 *     compiler), so it may exceed {@code wallTime} on several cores
 * @param peakHeapBytes the peak heap usage in bytes, which includes garbage not yet collected and so
 *     overestimates the live data
 * @param bytesWritten the bytes the process asked the kernel to write, or {@link #UNAVAILABLE} when the platform does
 *     not report it
 */
public record ResourceUsage(Duration wallTime, Duration cpuTime, long peakHeapBytes, long bytesWritten) {

    /** The value of {@code bytesWritten} when the platform does not report written bytes. */
    public static final long UNAVAILABLE = -1;

    private static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;
    private static final double MILLIS_PER_SECOND = 1000.0;
    private static final String NOT_AVAILABLE = "n/a";

    /**
     * Creates a usage.
     *
     * @throws NullPointerException if a duration is {@code null}
     */
    public ResourceUsage {
        Objects.requireNonNull(wallTime, "wallTime");
        Objects.requireNonNull(cpuTime, "cpuTime");
    }

    /**
     * Tells whether the written bytes were measured.
     *
     * @return {@code false} when {@code bytesWritten} is {@link #UNAVAILABLE}
     */
    public boolean hasBytesWritten() {
        return bytesWritten != UNAVAILABLE;
    }

    /**
     * Renders a duration in seconds, for the reports.
     *
     * @param duration the duration
     * @return the text, such as {@code 12.3 s}
     */
    static String seconds(Duration duration) {
        return String.format(Locale.ROOT, "%.1f s", duration.toMillis() / MILLIS_PER_SECOND);
    }

    /**
     * Renders a size in mebibytes, for the reports.
     *
     * @param bytes the size in bytes, or {@link #UNAVAILABLE}
     * @return the text, such as {@code 12.3 MiB}, or {@code n/a} when the size is unavailable
     */
    static String mebibytes(long bytes) {
        if (bytes == UNAVAILABLE) {
            return NOT_AVAILABLE;
        }
        return String.format(Locale.ROOT, "%.1f MiB", bytes / BYTES_PER_MEBIBYTE);
    }
}
