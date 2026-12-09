/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Builds a metadata {@link Filter} from {@code key=value} specifications: several values for the same key accept a
 * document that has any of them, and different keys must all match.
 */
public final class FilterParser {

    private static final String SEPARATOR = "=";

    private FilterParser() {}

    /**
     * Parses specifications of the form {@code key=value}, split at the first {@code =}, so that a value may contain
     * one.
     *
     * @param specifications the specifications, possibly none
     * @return the filter, or empty when there is no specification
     * @throws IllegalArgumentException if a specification has no {@code =}, or an empty key
     */
    public static Optional<Filter> parse(List<String> specifications) {
        Map<String, List<String>> valuesByKey = new LinkedHashMap<>();
        for (String specification : specifications) {
            int separator = specification.indexOf(SEPARATOR);
            if (separator <= 0) {
                throw new IllegalArgumentException(
                        String.format(Locale.ROOT, "--filter must be of the form key=value, got '%s'", specification));
            }
            valuesByKey
                    .computeIfAbsent(specification.substring(0, separator), key -> new ArrayList<>())
                    .add(specification.substring(separator + 1));
        }
        List<Filter> filters = new ArrayList<>();
        valuesByKey.forEach((key, values) ->
                filters.add(values.size() == 1 ? Filter.equal(key, values.get(0)) : Filter.anyOf(key, values)));
        return switch (filters.size()) {
            case 0 -> Optional.empty();
            case 1 -> Optional.of(filters.get(0));
            default -> Optional.of(Filter.allOf(filters.toArray(Filter[]::new)));
        };
    }
}
