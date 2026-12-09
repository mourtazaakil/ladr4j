/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.time.Duration;
import java.util.Objects;

/**
 * The resources a phase consumed, as measured by a {@link ResourceMeter}.
 *
 * @param wallTime the elapsed wall-clock time
 * @param cpuTime the CPU time of the whole process (all threads, including the garbage collector and the JIT
 *     compiler), so it may exceed {@code wallTime} on several cores; zero where the platform does not report it
 * @param peakHeapBytes the peak heap usage in bytes, which includes garbage not yet collected and so
 *     overestimates the live data
 * @param bytesWritten the bytes the process asked the kernel to write, or {@link #UNAVAILABLE} when the platform does
 *     not report it
 */
public record ResourceUsage(Duration wallTime, Duration cpuTime, long peakHeapBytes, long bytesWritten) {

    /** The value of {@code bytesWritten} when the platform does not report written bytes. */
    public static final long UNAVAILABLE = -1;

    /**
     * Creates a usage.
     *
     * @throws NullPointerException if a duration is {@code null}
     */
    public ResourceUsage {
        Objects.requireNonNull(wallTime, "wallTime");
        Objects.requireNonNull(cpuTime, "cpuTime");
    }
}
