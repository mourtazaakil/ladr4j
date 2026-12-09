/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.time.Duration;

/** How the reports show quantities. */
final class Formats {

    static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;

    private static final double NANOS_PER_SECOND = 1e9;
    private static final double NANOS_PER_MILLISECOND = 1e6;

    private Formats() {}

    static String seconds(Duration duration) {
        return Messages.format("unit.seconds", duration.toNanos() / NANOS_PER_SECOND);
    }

    static double milliseconds(Duration duration) {
        return duration.toNanos() / NANOS_PER_MILLISECOND;
    }

    /** Shows a size in mebibytes, or the placeholder for {@link ResourceUsage#UNAVAILABLE}. */
    static String mebibytes(long bytes) {
        return bytes == ResourceUsage.UNAVAILABLE
                ? Messages.get("unavailable")
                : Messages.format("unit.mebibytes", bytes / BYTES_PER_MEBIBYTE);
    }
}
