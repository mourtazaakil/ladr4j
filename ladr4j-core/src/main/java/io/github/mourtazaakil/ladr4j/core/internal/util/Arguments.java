/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.util;

import java.util.Objects;

/** Validates arguments at the API boundary, with messages that name the argument and the offending value. */
public final class Arguments {

    private Arguments() {}

    /**
     * Returns {@code value} if it is neither {@code null} nor blank.
     *
     * @param value the value to check
     * @param name the name of the argument, used in the error message
     * @return {@code value}
     * @throws NullPointerException if {@code value} is {@code null}
     * @throws IllegalArgumentException if {@code value} is blank
     */
    public static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    /**
     * Returns {@code value} if it is strictly positive.
     *
     * @param value the value to check
     * @param name the name of the argument, used in the error message
     * @return {@code value}
     * @throws IllegalArgumentException if {@code value} is zero or negative
     */
    public static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, but was " + value);
        }
        return value;
    }

    /**
     * Returns {@code value} if it is strictly positive.
     *
     * @param value the value to check
     * @param name the name of the argument, used in the error message
     * @return {@code value}
     * @throws IllegalArgumentException if {@code value} is zero, negative or not a number
     */
    public static double requirePositive(double value, String name) {
        if (!(value > 0)) {
            throw new IllegalArgumentException(name + " must be positive, but was " + value);
        }
        return value;
    }
}
