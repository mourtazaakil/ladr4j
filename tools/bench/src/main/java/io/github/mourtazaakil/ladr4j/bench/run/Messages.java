/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.util.Locale;
import java.util.ResourceBundle;
import org.jspecify.annotations.Nullable;

/**
 * Looks up the texts of this module in its resource bundle, whatever the default locale.
 *
 * <p>The bundle is {@code ladr4j-bench.properties}.
 */
final class Messages {

    private static final ResourceBundle BUNDLE = ResourceBundle.getBundle("ladr4j-bench", Locale.ROOT);

    private Messages() {}

    /**
     * Returns the text of a key.
     *
     * @param key the key of the text
     * @return the text
     */
    static String get(String key) {
        return BUNDLE.getString(key);
    }

    /**
     * Formats the template of a key with positional arguments.
     *
     * @param key the key of the template, a {@link java.util.Formatter} format string
     * @param arguments the values to insert
     * @return the text
     */
    static String format(String key, @Nullable Object... arguments) {
        return String.format(Locale.ROOT, get(key), arguments);
    }
}
