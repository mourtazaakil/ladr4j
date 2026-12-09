/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import java.util.Locale;
import java.util.ResourceBundle;
import org.jspecify.annotations.Nullable;

/** The sentences the commands print, kept with the help texts in one resource bundle. */
public final class Messages {

    private static final ResourceBundle BUNDLE = ResourceBundle.getBundle("ladr4j-cli", Locale.ROOT);

    private Messages() {}

    static ResourceBundle bundle() {
        return BUNDLE;
    }

    /**
     * Formats a sentence of the bundle.
     *
     * @param key the key of the template, a {@link java.util.Formatter} format string
     * @param arguments the values to insert
     * @return the text
     */
    public static String format(String key, @Nullable Object... arguments) {
        return String.format(Locale.ROOT, BUNDLE.getString(key), arguments);
    }
}
