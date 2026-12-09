/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import java.nio.file.Files;
import java.nio.file.Path;

/** Checks the values of options before any work starts, so that a bad value fails in one line naming it. */
public final class OptionChecks {

    private OptionChecks() {}

    /**
     * Requires a number not below a minimum.
     *
     * @param option the name of the option, as typed
     * @param value the value of the option
     * @param minimum the smallest accepted value
     * @throws IllegalArgumentException if the value is below the minimum
     */
    public static void atLeast(String option, long value, long minimum) {
        if (value < minimum) {
            throw new IllegalArgumentException(Messages.format("error.option-too-small", option, minimum, value));
        }
    }

    /**
     * Requires a name that is a single path segment, so that it cannot lead outside the directory it is joined to.
     *
     * @param option the name of the option, as typed
     * @param value the value of the option
     * @throws IllegalArgumentException if the value is empty, or has a separator, or is {@code .} or {@code ..}
     */
    public static void singleSegment(String option, String value) {
        Path path = Path.of(value);
        if (value.isEmpty() || !path.equals(path.getFileName()) || value.equals(".") || value.equals("..")) {
            throw new IllegalArgumentException(Messages.format("error.option-segment", option, value));
        }
    }

    /**
     * Requires that the directory of a file to write exists, so that a run does not fail on it at the end.
     *
     * @param option the name of the option, as typed
     * @param file the file
     * @throws IllegalArgumentException if the directory does not exist
     */
    public static void existingParent(String option, Path file) {
        Path parent = file.toAbsolutePath().getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new IllegalArgumentException(Messages.format("error.option-parent", option, file));
        }
    }
}
