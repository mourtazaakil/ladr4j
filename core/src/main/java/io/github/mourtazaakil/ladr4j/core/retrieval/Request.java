/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A query to a {@link Retriever}.
 *
 * @param query the text of the query, not blank
 * @param limit the maximum number of hits to return, strictly positive
 * @param filter the condition every hit must meet, or {@code null} to accept every document
 */
public record Request(String query, int limit, @Nullable Filter filter) {

    /**
     * Creates a request.
     *
     * @throws NullPointerException if {@code query} is {@code null}
     * @throws IllegalArgumentException if {@code query} is blank or {@code limit} is not strictly positive
     */
    public Request {
        Arguments.requireNonBlank(query, "query");
        Arguments.requirePositive(limit, "limit");
    }

    /**
     * Creates a request without filter.
     *
     * @param query the text of the query, not blank
     * @param limit the maximum number of hits to return, strictly positive
     * @return the request
     */
    public static Request of(String query, int limit) {
        return new Request(query, limit, null);
    }

    /**
     * Returns a copy of this request that accepts only the documents a filter accepts.
     *
     * @param newFilter the filter
     * @return the new request
     */
    public Request withFilter(Filter newFilter) {
        return new Request(query, limit, Objects.requireNonNull(newFilter, "newFilter"));
    }
}
