/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Renders the tables of the reports: a label column followed by right-aligned columns. */
final class Markdown {

    private static final String CELL_SEPARATOR = " | ";
    private static final String LABEL_RULE = "---";
    private static final String VALUE_RULE = "---:";
    private static final String PIPE = "|";
    private static final String ESCAPED_PIPE = "\\|";
    private static final String LINE_END = "\n";

    private Markdown() {}

    /** Renders a title, a blank line and a table, every line ended by {@code \n}. */
    static String titled(String title, List<String> header, List<List<String>> rows) {
        var text = new StringBuilder(title).append(LINE_END).append(LINE_END).append(row(header));
        text.append(row(rule(header.size())));
        rows.forEach(cells -> text.append(row(cells)));
        return text.toString();
    }

    private static List<String> rule(int columns) {
        return Stream.concat(Stream.of(LABEL_RULE), Collections.nCopies(columns - 1, VALUE_RULE).stream())
                .toList();
    }

    private static String row(List<String> cells) {
        return cells.stream()
                .map(cell -> cell.replace(PIPE, ESCAPED_PIPE))
                .collect(Collectors.joining(CELL_SEPARATOR, "| ", " |" + LINE_END));
    }
}
