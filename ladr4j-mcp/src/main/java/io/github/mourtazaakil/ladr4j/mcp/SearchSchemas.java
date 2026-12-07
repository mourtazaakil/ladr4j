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

    private static final String QUERY_DESCRIPTION =
            "What to look for, in natural language. A question or a few descriptive words work best.";
    private static final String LIMIT_DESCRIPTION = "Maximum number of passages to return.";
    private static final String HITS_DESCRIPTION = "The passages found, most relevant first.";
    private static final String ID_DESCRIPTION = "Identifier of the passage in the corpus.";
    private static final String SCORE_DESCRIPTION = "Relevance of the passage; comparable within one search only.";
    private static final String TEXT_DESCRIPTION = "Full text of the passage.";
    private static final String METADATA_DESCRIPTION = "Metadata of the passage, such as its source.";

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
                        Map.of(TYPE, STRING, MIN_LENGTH, 1, DESCRIPTION, QUERY_DESCRIPTION),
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
                                LIMIT_DESCRIPTION)),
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
                        Map.of(TYPE, STRING, DESCRIPTION, ID_DESCRIPTION),
                        SearchTool.SCORE,
                        Map.of(TYPE, NUMBER, DESCRIPTION, SCORE_DESCRIPTION),
                        SearchTool.TEXT,
                        Map.of(TYPE, STRING, DESCRIPTION, TEXT_DESCRIPTION),
                        SearchTool.METADATA,
                        Map.of(
                                TYPE,
                                OBJECT,
                                ADDITIONAL_PROPERTIES,
                                Map.of(TYPE, STRING),
                                DESCRIPTION,
                                METADATA_DESCRIPTION)),
                REQUIRED,
                List.of(SearchTool.ID, SearchTool.SCORE, SearchTool.TEXT, SearchTool.METADATA));
        return Map.of(
                TYPE,
                OBJECT,
                PROPERTIES,
                Map.of(SearchTool.HITS, Map.of(TYPE, ARRAY, ITEMS, hit, DESCRIPTION, HITS_DESCRIPTION)),
                REQUIRED,
                List.of(SearchTool.HITS));
    }
}
