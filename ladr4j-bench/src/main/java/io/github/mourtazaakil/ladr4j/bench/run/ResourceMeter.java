/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import com.sun.management.OperatingSystemMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Meters the resources a phase consumes: wall-clock time, process CPU time, peak heap and bytes written.
 *
 * <p>Start a meter before the phase and call {@link #stop()} after it:
 *
 * <pre>{@code
 * ResourceMeter meter = ResourceMeter.start();
 * corpus.add(documents);
 * corpus.commit();
 * ResourceUsage usage = meter.stop();
 * }</pre>
 *
 * <p>The measures are process-wide, so run one metered phase at a time and expect other threads of the process to be
 * counted. Limits:
 *
 * <ul>
 *   <li>CPU time is that of the whole process, including garbage collection and JIT compilation.
 *   <li>Peak heap is the sum of the peaks of the heap memory pools, reset when the meter starts. It includes garbage not
 *       yet collected, so it is an upper bound of the live data, and depends on the collector and the heap size.
 *   <li>Bytes written is the {@code write_bytes} counter of {@code /proc/self/io} (Linux): what the process asked the
 *       kernel to write, including Lucene merges and rewritten segments, whether or not the data reached the disk. On
 *       other platforms it is {@link ResourceUsage#UNAVAILABLE}.
 * </ul>
 *
 * <p>Instances are not thread-safe.
 */
public final class ResourceMeter {

    private static final Path PROCESS_IO = Path.of("/proc/self/io");
    private static final String WRITE_BYTES_PREFIX = "write_bytes:";

    private final long startNanos;
    private final long startCpuNanos;
    private final long startBytesWritten;
    private boolean stopped;

    private ResourceMeter() {
        List<MemoryPoolMXBean> heapPools = heapPools();
        heapPools.forEach(MemoryPoolMXBean::resetPeakUsage);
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
            throw new IllegalStateException("The meter was already stopped");
        }
        stopped = true;
        long wallNanos = System.nanoTime() - startNanos;
        long cpuNanos = processCpuNanos() - startCpuNanos;
        long written = bytesWritten();
        long peakHeap = heapPools().stream()
                .mapToLong(pool -> pool.getPeakUsage().getUsed())
                .sum();
        long bytes = startBytesWritten == ResourceUsage.UNAVAILABLE || written == ResourceUsage.UNAVAILABLE
                ? ResourceUsage.UNAVAILABLE
                : written - startBytesWritten;
        return new ResourceUsage(Duration.ofNanos(wallNanos), Duration.ofNanos(cpuNanos), peakHeap, bytes);
    }

    private static List<MemoryPoolMXBean> heapPools() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP)
                .toList();
    }

    private static long processCpuNanos() {
        return ((OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
    }

    /** Reads {@code write_bytes} from the process I/O counters, or returns {@link ResourceUsage#UNAVAILABLE}. */
    private static long bytesWritten() {
        try {
            for (String line : Files.readAllLines(PROCESS_IO)) {
                if (line.startsWith(WRITE_BYTES_PREFIX)) {
                    return Long.parseLong(
                            line.substring(WRITE_BYTES_PREFIX.length()).trim());
                }
            }
        } catch (IOException | RuntimeException e) {
            return ResourceUsage.UNAVAILABLE;
        }
        return ResourceUsage.UNAVAILABLE;
    }
}
