/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.Hit;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The {@code search} tool: describes it to the client and answers its calls from a retriever. */
final class SearchTool {

    static final String NAME = "search";

    // JSON field names of the search tool.
    static final String QUERY = "query";
    static final String LIMIT = "limit";
    static final String HITS = "hits";
    static final String ID = "id";
    static final String SCORE = "score";
    static final String TEXT = "text";
    static final String METADATA = "metadata";

    private static final String TITLE = Messages.get("title");
    private static final String DESCRIPTION = Messages.get("description");
    private static final String NO_HITS = Messages.get("no-hits");
    private static final String SEARCH_FAILED = Messages.get("search-failed");
    private static final String HIT_HEADER = Messages.get("hit-header");
    private static final String TEXT_INDENT = "   ";
    private static final String LINE_SEPARATOR = "\n";
    private static final String BLANK_LINE = "\n\n";

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchTool.class);

    private final Retriever retriever;
    private final Ladr4jMcpServer.Config config;

    SearchTool(Retriever retriever, Ladr4jMcpServer.Config config) {
        this.retriever = retriever;
        this.config = config;
    }

    /** Returns the description of the tool that the client lists. */
    Tool definition() {
        return Tool.builder(NAME, SearchSchemas.input(config))
                .title(TITLE)
                .description(DESCRIPTION)
                .outputSchema(SearchSchemas.output())
                .annotations(ToolAnnotations.builder()
                        .title(TITLE)
                        .readOnlyHint(true)
                        .destructiveHint(false)
                        .idempotentHint(true)
                        .openWorldHint(false)
                        .build())
                .build();
    }

    /**
     * Answers a call. An invalid argument or a failing retriever is reported as a tool error, never thrown: the server
     * keeps serving.
     */
    CallToolResult call(CallToolRequest request) {
        Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
        Request search;
        try {
            search = Request.of(query(arguments), limit(arguments));
        } catch (IllegalArgumentException e) {
            return failure(Objects.toString(e.getMessage(), ""));
        }
        try {
            List<Hit> hits = retriever.retrieve(search).hits();
            return CallToolResult.builder()
                    .structuredContent(structured(hits))
                    .addTextContent(render(hits))
                    .build();
        } catch (RuntimeException e) {
            LOGGER.warn("The search failed", e);
            return failure(SEARCH_FAILED);
        }
    }

    private static String query(Map<String, Object> arguments) {
        if (arguments.get(QUERY) instanceof String query && !query.isBlank()) {
            return query;
        }
        throw new IllegalArgumentException(Messages.format("query-invalid", QUERY));
    }

    private int limit(Map<String, Object> arguments) {
        Object value = arguments.get(LIMIT);
        if (value == null) {
            return config.defaultLimit();
        }
        if (value instanceof Number number
                && number.longValue() == number.doubleValue()
                && number.longValue() >= 1
                && number.longValue() <= config.maxLimit()) {
            return number.intValue();
        }
        throw new IllegalArgumentException(Messages.format("limit-invalid", LIMIT, config.maxLimit(), value));
    }

    private static Map<String, Object> structured(List<Hit> hits) {
        List<Map<String, Object>> entries = new ArrayList<>(hits.size());
        for (Hit hit : hits) {
            Document document = hit.document();
            entries.add(Map.of(
                    ID,
                    document.id(),
                    SCORE,
                    hit.score(),
                    TEXT,
                    document.text(),
                    METADATA,
                    new TreeMap<>(document.metadata())));
        }
        return Map.of(HITS, entries);
    }

    private static String render(List<Hit> hits) {
        if (hits.isEmpty()) {
            return NO_HITS;
        }
        List<String> blocks = new ArrayList<>(hits.size());
        for (int index = 0; index < hits.size(); index++) {
            blocks.add(renderHit(index + 1, hits.get(index)));
        }
        return String.join(BLANK_LINE, blocks);
    }

    private static String renderHit(int rank, Hit hit) {
        Document document = hit.document();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, HIT_HEADER, rank, document.id(), hit.score()));
        new TreeMap<>(document.metadata()).forEach((key, value) -> lines.add(TEXT_INDENT + key + ": " + value));
        lines.add(TEXT_INDENT + document.text().replace(LINE_SEPARATOR, LINE_SEPARATOR + TEXT_INDENT));
        return String.join(LINE_SEPARATOR, lines);
    }

    private static CallToolResult failure(String message) {
        return CallToolResult.builder().addTextContent(message).isError(true).build();
    }
}
