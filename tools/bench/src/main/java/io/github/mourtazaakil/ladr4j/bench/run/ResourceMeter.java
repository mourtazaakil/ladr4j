/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.time.Duration;
import java.util.List;

/**
 * Meters the wall-clock time, process CPU time, peak heap and bytes written of a phase, from start to {@link #stop()}.
 *
 * <p>Measures are process-wide: run one metered phase at a time. CPU time includes the GC and the JIT; peak heap includes
 * uncollected garbage; bytes written is Linux's {@code /proc/self/io} {@code write_bytes}, else
 * {@link ResourceUsage#UNAVAILABLE}. Not thread-safe.
 */
public final class ResourceMeter {

    private static final List<MemoryPoolMXBean> HEAP_POOLS = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == MemoryType.HEAP)
            .toList();

    private final long startNanos;
    private final long startCpuNanos;
    private final long startBytesWritten;
    private boolean stopped;

    private ResourceMeter() {
        HEAP_POOLS.forEach(MemoryPoolMXBean::resetPeakUsage);
        startBytesWritten = bytesWritten();
        startCpuNanos = processCpuNanos();
        startNanos = System.nanoTime();
    }

    /**
     * Starts a meter: resets the peak heap and records the current time, CPU time and bytes written.
     *
     * @return the running meter
     */
    public static ResourceMeter start() {
        return new ResourceMeter();
    }

    /**
     * Stops the meter and returns what the phase consumed since {@link #start()}.
     *
     * @return the usage
     * @throws IllegalStateException if the meter was already stopped
     */
    public ResourceUsage stop() {
        if (stopped) {
            throw new IllegalStateException("the meter was already stopped");
        }
        stopped = true;
        long wallNanos = System.nanoTime() - startNanos;
        long cpuNanos = processCpuNanos() - startCpuNanos;
        long written = bytesWritten();
        long peakHeap = HEAP_POOLS.stream()
                .mapToLong(pool -> pool.getPeakUsage().getUsed())
                .sum();
        long bytes = startBytesWritten == ResourceUsage.UNAVAILABLE || written == ResourceUsage.UNAVAILABLE
                ? ResourceUsage.UNAVAILABLE
                : written - startBytesWritten;
        return new ResourceUsage(Duration.ofNanos(wallNanos), Duration.ofNanos(cpuNanos), peakHeap, bytes);
    }

    /** The CPU time of the process, zero where the platform does not report it. */
    private static long processCpuNanos() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os
                ? Math.max(0, os.getProcessCpuTime())
                : 0;
    }

    private static long bytesWritten() {
        return ProcessIo.writeBytes().orElse(ResourceUsage.UNAVAILABLE);
    }
}
