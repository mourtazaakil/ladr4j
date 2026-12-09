/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import java.util.List;
import java.util.Map;

/** The JSON Schemas of the {@code search} tool: what it accepts and what it returns. */
final class SearchSchemas {

    private static final String TYPE = "type";
    private static final String OBJECT = "object";
    private static final String STRING = "string";
    private static final String INTEGER = "integer";
    private static final String NUMBER = "number";
    private static final String ARRAY = "array";
    private static final String PROPERTIES = "properties";
    private static final String REQUIRED = "required";
    private static final String ITEMS = "items";
    private static final String DESCRIPTION = "description";
    private static final String MINIMUM = "minimum";
    private static final String MAXIMUM = "maximum";
    private static final String DEFAULT = "default";
    private static final String MIN_LENGTH = "minLength";
    private static final String ADDITIONAL_PROPERTIES = "additionalProperties";

    private SearchSchemas() {}

    /**
     * Returns the schema of the arguments of the tool.
     *
     * @param config the limits of the server
     * @return the schema
     */
    static Map<String, Object> input(Ladr4jMcpServer.Config config) {
        return Map.of(
                TYPE,
                OBJECT,
                PROPERTIES,
                Map.of(
                        SearchTool.QUERY,
                        Map.of(TYPE, STRING, MIN_LENGTH, 1, DESCRIPTION, SearchText.of(SearchTool.QUERY)),
                        SearchTool.LIMIT,
                        Map.of(
                                TYPE,
                                INTEGER,
                                MINIMUM,
                                1,
                                MAXIMUM,
                                config.maxLimit(),
                                DEFAULT,
                                config.defaultLimit(),
                                DESCRIPTION,
                                SearchText.of(SearchTool.LIMIT))),
                REQUIRED,
                List.of(SearchTool.QUERY));
    }

    /**
     * Returns the schema of the structured result of the tool.
     *
     * @return the schema
     */
    static Map<String, Object> output() {
        Map<String, Object> hit = Map.of(
                TYPE,
                OBJECT,
                PROPERTIES,
                Map.of(
                        SearchTool.ID,
                        Map.of(TYPE, STRING, DESCRIPTION, SearchText.of(SearchTool.ID)),
                        SearchTool.SCORE,
                        Map.of(TYPE, NUMBER, DESCRIPTION, SearchText.of(SearchTool.SCORE)),
                        SearchTool.TEXT,
                        Map.of(TYPE, STRING, DESCRIPTION, SearchText.of(SearchTool.TEXT)),
                        SearchTool.METADATA,
                        Map.of(
                                TYPE,
                                OBJECT,
                                ADDITIONAL_PROPERTIES,
                                Map.of(TYPE, STRING),
                                DESCRIPTION,
                                SearchText.of(SearchTool.METADATA))),
                REQUIRED,
                List.of(SearchTool.ID, SearchTool.SCORE, SearchTool.TEXT, SearchTool.METADATA));
        return Map.of(
                TYPE,
                OBJECT,
                PROPERTIES,
                Map.of(SearchTool.HITS, Map.of(TYPE, ARRAY, ITEMS, hit, DESCRIPTION, SearchText.of(SearchTool.HITS))),
                REQUIRED,
                List.of(SearchTool.HITS));
    }
}
