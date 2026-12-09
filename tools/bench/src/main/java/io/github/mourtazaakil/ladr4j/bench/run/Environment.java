/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.util.Locale;
import java.util.ResourceBundle;

/**
 * The environment a benchmark ran in, so that results can be compared fairly.
 *
 * @param javaVersion the Java runtime version
 * @param javaVendor the Java runtime vendor
 * @param processors the number of processors available to the JVM
 * @param maxHeapBytes the maximum heap size in bytes
 * @param vectorModule whether the {@code jdk.incubator.vector} module is present in the runtime
 * @param osName the operating system name
 * @param osArchitecture the CPU architecture
 */
public record Environment(
        String javaVersion,
        String javaVendor,
        int processors,
        long maxHeapBytes,
        boolean vectorModule,
        String osName,
        String osArchitecture) {

    private static final ResourceBundle TEMPLATES = ResourceBundle.getBundle("ladr4j-bench", Locale.ROOT);
    private static final String VECTOR_MODULE_NAME = "jdk.incubator.vector";
    private static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;

    /**
     * Describes the running JVM and operating system.
     *
     * @return the current environment
     */
    public static Environment current() {
        Runtime runtime = Runtime.getRuntime();
        return new Environment(
                Runtime.version().toString(),
                System.getProperty("java.vendor", ""),
                runtime.availableProcessors(),
                runtime.maxMemory(),
                ModuleLayer.boot().findModule(VECTOR_MODULE_NAME).isPresent(),
                System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""));
    }

    /**
     * Renders the environment on one line.
     *
     * @return the text, without a line terminator
     */
    public String toLine() {
        return String.format(
                Locale.ROOT,
                TEMPLATES.getString("environment"),
                javaVersion,
                javaVendor,
                processors,
                maxHeapBytes / BYTES_PER_MEBIBYTE,
                vectorModule ? VECTOR_MODULE_NAME + " present" : VECTOR_MODULE_NAME + " absent",
                osName,
                osArchitecture);
    }
}
