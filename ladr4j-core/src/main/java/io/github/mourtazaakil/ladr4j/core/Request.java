/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;

/**
 * A query to a {@link Retriever}.
 *
 * @param query the text of the query, not blank
 * @param limit the maximum number of hits to return, strictly positive
 */
public record Request(String query, int limit) {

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
     * Creates a request.
     *
     * @param query the text of the query, not blank
     * @param limit the maximum number of hits to return, strictly positive
     * @return the request
     */
    public static Request of(String query, int limit) {
        return new Request(query, limit);
    }
}
