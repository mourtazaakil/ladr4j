/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A condition on the metadata of documents. A retriever given a filter returns only the documents it accepts.
 *
 * <p>Values are compared exactly, as strings, as they were given in {@link Document#metadata()}. A document without the
 * key is not accepted. BM25 and HNSW search hand the filter to Lucene; exact search and LADR evaluate it once per
 * request into a bit set and check each candidate against it.
 *
 * <pre>{@code
 * Filter filter = Filter.allOf(Filter.equal("tenant", "acme"), Filter.anyOf("lang", List.of("en", "fr")));
 * retriever.retrieve(Request.of("refund policy", 5).withFilter(filter));
 * }</pre>
 */
public sealed interface Filter {

    /**
     * Accepts the documents whose metadata maps a key to a value.
     *
     * @param key the metadata key, not blank
     * @param value the value
     * @return the filter
     */
    static Filter equal(String key, String value) {
        return new Equal(key, value);
    }

    /**
     * Accepts the documents whose metadata maps a key to one of some values.
     *
     * @param key the metadata key, not blank
     * @param values the accepted values, at least one
     * @return the filter
     */
    static Filter anyOf(String key, Collection<String> values) {
        return new AnyOf(key, Set.copyOf(Objects.requireNonNull(values, "values")));
    }

    /**
     * Accepts the documents that every one of some filters accepts.
     *
     * @param filters the filters, at least one
     * @return the filter
     */
    static Filter allOf(Filter... filters) {
        return new AllOf(List.of(Objects.requireNonNull(filters, "filters")));
    }

    /**
     * Accepts the documents whose metadata maps {@link #key()} to {@link #value()}.
     *
     * @param key the metadata key, not blank
     * @param value the value
     */
    record Equal(String key, String value) implements Filter {

        /**
         * Creates the filter.
         *
         * @throws NullPointerException if an argument is {@code null}
         * @throws IllegalArgumentException if {@code key} is blank
         */
        public Equal {
            Arguments.requireNonBlank(key, "key");
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * Accepts the documents whose metadata maps {@link #key()} to one of {@link #values()}.
     *
     * @param key the metadata key, not blank
     * @param values the accepted values, at least one
     */
    record AnyOf(String key, Set<String> values) implements Filter {

        /**
         * Creates the filter.
         *
         * @throws NullPointerException if an argument or a value is {@code null}
         * @throws IllegalArgumentException if {@code key} is blank or {@code values} is empty
         */
        public AnyOf {
            Arguments.requireNonBlank(key, "key");
            values = Set.copyOf(Objects.requireNonNull(values, "values"));
            if (values.isEmpty()) {
                throw new IllegalArgumentException("values must not be empty");
            }
        }
    }

    /**
     * Accepts the documents that every one of {@link #filters()} accepts.
     *
     * @param filters the filters, at least one
     */
    record AllOf(List<Filter> filters) implements Filter {

        /**
         * Creates the filter.
         *
         * @throws NullPointerException if an argument or a filter is {@code null}
         * @throws IllegalArgumentException if {@code filters} is empty
         */
        public AllOf {
            filters = List.copyOf(Objects.requireNonNull(filters, "filters"));
            if (filters.isEmpty()) {
                throw new IllegalArgumentException("filters must not be empty");
            }
        }
    }
}
