/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import io.github.mourtazaakil.ladr4j.core.Document;
import io.github.mourtazaakil.ladr4j.core.Hit;
import io.github.mourtazaakil.ladr4j.core.Request;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The {@code search} tool: describes it to the client and answers its calls from a retriever. */
final class SearchTool {

    /** Name of the tool. */
    static final String NAME = "search";

    /** Name of the argument that holds the query. */
    static final String QUERY = "query";

    /** Name of the argument that holds the maximum number of hits. */
    static final String LIMIT = "limit";

    /** Name of the structured result field that holds the hits. */
    static final String HITS = "hits";

    /** Name of the hit field that holds the document id. */
    static final String ID = "id";

    /** Name of the hit field that holds the score. */
    static final String SCORE = "score";

    /** Name of the hit field that holds the document text. */
    static final String TEXT = "text";

    /** Name of the hit field that holds the document metadata. */
    static final String METADATA = "metadata";

    private static final String TITLE = "Search the corpus";
    private static final String DESCRIPTION = """
            Searches a corpus of passages by meaning and by keywords, and returns the passages that best match \
            the query, most relevant first. Call it whenever the answer may be in the corpus: to look up facts, \
            documentation or notes you do not already know, or to find the source of a statement. Prefer a \
            natural-language question or descriptive phrase over a single keyword, and search again with different \
            wording if the first results are not relevant. Each result has the id of the passage, a relevance score \
            (comparable within one search only), the full text and its metadata.""";

    private static final String NO_HITS = "No passage matches the query.";
    private static final String TEXT_INDENT = "   ";
    private static final String LINE_SEPARATOR = "\n";
    private static final String BLANK_LINE = "\n\n";

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchTool.class);

    private final Retriever retriever;
    private final Ladr4jMcpServer.Config config;
    // Calls that started and whose response is not yet written, and, among them, those that returned a result.
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger unwritten = new AtomicInteger();
    private final Object idle = new Object();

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
    CallToolResult call(McpSyncServerExchange exchange, CallToolRequest request) {
        inFlight.incrementAndGet();
        try {
            return answer(request);
        } finally {
            unwritten.incrementAndGet();
        }
    }

    /**
     * Tells that a response was written to the client. A call stays in flight until then: the SDK writes the answer
     * after this tool returned it, and drops it if the input already ended.
     */
    void responseWritten() {
        if (unwritten.getAndUpdate(count -> Math.max(0, count - 1)) > 0 && inFlight.decrementAndGet() == 0) {
            synchronized (idle) {
                idle.notifyAll();
            }
        }
    }

    /**
     * Waits until every call that started has had its response written.
     *
     * @param timeout the longest time to wait
     * @return {@code true} if no call is in flight, {@code false} if the timeout elapsed first or the thread was
     *     interrupted
     */
    boolean awaitIdle(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (idle) {
            while (inFlight.get() > 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return false;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(idle, remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return true;
    }

    private CallToolResult answer(CallToolRequest request) {
        Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
        try {
            List<Hit> hits = retriever
                    .retrieve(Request.of(query(arguments), limit(arguments)))
                    .hits();
            return CallToolResult.builder()
                    .structuredContent(structured(hits))
                    .addTextContent(render(hits))
                    .build();
        } catch (IllegalArgumentException e) {
            return failure(Objects.toString(e.getMessage(), ""));
        } catch (RuntimeException e) {
            LOGGER.warn("The search failed", e);
            return failure(String.format(Locale.ROOT, "%s: %s", e.getClass().getSimpleName(), e.getMessage()));
        }
    }

    private static String query(Map<String, Object> arguments) {
        if (arguments.get(QUERY) instanceof String query && !query.isBlank()) {
            return query;
        }
        throw new IllegalArgumentException(
                String.format(Locale.ROOT, "'%s' is required and must be a non-blank string", QUERY));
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
        throw new IllegalArgumentException(String.format(
                Locale.ROOT, "'%s' must be an integer between 1 and %d, got %s", LIMIT, config.maxLimit(), value));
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
        lines.add(String.format(Locale.ROOT, "%d. %s (score %.4f)", rank, document.id(), hit.score()));
        new TreeMap<>(document.metadata())
                .forEach((key, value) -> lines.add(String.format(Locale.ROOT, "   %s: %s", key, value)));
        lines.add(TEXT_INDENT + document.text().replace(LINE_SEPARATOR, LINE_SEPARATOR + TEXT_INDENT));
        return String.join(LINE_SEPARATOR, lines);
    }

    private static CallToolResult failure(String message) {
        return CallToolResult.builder().addTextContent(message).isError(true).build();
    }
}
