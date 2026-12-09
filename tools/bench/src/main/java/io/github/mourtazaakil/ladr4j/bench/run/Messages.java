/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.util.Locale;
import java.util.ResourceBundle;

/** The words and templates of the reports, which live in {@code ladr4j-bench.properties}. */
final class Messages {

    private static final ResourceBundle BUNDLE = ResourceBundle.getBundle("ladr4j-bench", Locale.ROOT);

    private Messages() {}

    static String get(String key) {
        return BUNDLE.getString(key);
    }

    /** Formats the template of a key with positional arguments, whatever the default locale. */
    static String format(String key, Object... arguments) {
        return String.format(Locale.ROOT, get(key), arguments);
    }
}
