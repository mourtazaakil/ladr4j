/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import java.util.Locale;
import java.util.ResourceBundle;

/** The human-facing texts of the {@code search} tool, kept in a resource file instead of the code. */
final class SearchText {

    private static final ResourceBundle TEXTS = ResourceBundle.getBundle("ladr4j-mcp", Locale.ROOT);

    private SearchText() {}

    /**
     * Returns a text of the tool.
     *
     * @param key the key in {@code ladr4j-mcp.properties}
     * @return the text
     */
    static String of(String key) {
        return TEXTS.getString(key);
    }
}
