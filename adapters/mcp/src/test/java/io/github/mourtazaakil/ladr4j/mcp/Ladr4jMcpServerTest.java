/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Timeout(30)
class Ladr4jMcpServerTest {

    private static final int DIMENSION = 64;
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final String SEARCH = "search";
    private static final String SOURCE_KEY = "source";
    private static final String SOURCE = "geography.md";
    private static final String CAPITAL_QUERY = "capital of France";
    private static final int BUFFER_SIZE = 1 << 16;
    private static final int READ_TIMEOUT_MILLIS = 10_000;
    private static final int DEFAULT_LIMIT = 2;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path directory;

    private Corpus corpus;
    private Retriever retriever;
    private Ladr4jMcpServer server;
    private Client client;
    private CompletableFuture<Void> serving;

    @BeforeEach
    void startServer() throws IOException {
        corpus = Corpus.open(
                directory, Corpus.Config.of(new HashingEncoder(DIMENSION, VectorSimilarityFunction.DOT_PRODUCT)));
        corpus.add(List.of(
                Document.of("paris", "Paris is the capital of France", Map.of(SOURCE_KEY, SOURCE)),
                Document.of("everest", "Mount Everest is the highest mountain on Earth"),
                Document.of("python", "Python is a programming language")));
        corpus.commit();
        var adaptive = AdaptiveLadrRetriever.of(corpus);
        retriever = adaptive;
        server = Ladr4jMcpServer.of(
                request -> retriever.retrieve(request),
                Ladr4jMcpServer.Config.defaults().withDefaultLimit(DEFAULT_LIMIT));
        client = new Client();
        serving = CompletableFuture.runAsync(() -> server.serve(client.serverInput(), client.serverOutput()));
        client.initialize();
    }

    @AfterEach
    void stopServer() {
        server.close();
        serving.join();
        client.close();
        corpus.close();
    }

    @Test
    void listsTheSearchToolWithItsInputSchema() {
        JsonNode tool = client.call("tools/list", Map.of()).path("tools").get(0);

        assertThat(tool.path("name").asString()).isEqualTo(SEARCH);
        assertThat(tool.path("description").asString()).isNotBlank();
        assertThat(tool.path("inputSchema").path("required").get(0).asString()).isEqualTo("query");
        assertThat(tool.path("inputSchema").path("properties").has("limit")).isTrue();
    }

    @Test
    void returnsTheRelevantDocumentAsStructuredAndTextContent() {
        JsonNode result = search(Map.of("query", CAPITAL_QUERY, "limit", 1));

        assertThat(result.path("isError").asBoolean()).isFalse();
        JsonNode hits = result.path("structuredContent").path("hits");
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).path("id").asString()).isEqualTo("paris");
        assertThat(hits.get(0).path("text").asString()).contains("capital of France");
        assertThat(hits.get(0).path("metadata").path(SOURCE_KEY).asString()).isEqualTo(SOURCE);
        assertThat(result.path("content").get(0).path("text").asString())
                .contains("paris")
                .contains("capital of France");
    }

    @Test
    void usesTheDefaultLimitWhenTheAgentGivesNone() {
        JsonNode result = search(Map.of("query", "is"));

        assertThat(result.path("structuredContent").path("hits")).hasSize(DEFAULT_LIMIT);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Ladr4jMcpServer.Config.DEFAULT_MAX_LIMIT + 1})
    void reportsALimitOutOfRangeAsAToolError(int limit) {
        JsonNode result = search(Map.of("query", CAPITAL_QUERY, "limit", limit));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asString()).contains("limit");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void reportsABlankQueryAsAToolError(String query) {
        JsonNode result = search(Map.of("query", query));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asString()).contains("query");
    }

    @Test
    void reportsAFailingRetrieverAsAGenericToolError() {
        retriever = request -> {
            throw new IllegalStateException("secret detail");
        };

        JsonNode result = search(Map.of("query", CAPITAL_QUERY));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asString())
                .isNotBlank()
                .doesNotContain("secret detail")
                .doesNotContain("IllegalStateException");
    }

    @Test
    void keepsServingAfterAToolError() {
        search(Map.of("query", CAPITAL_QUERY, "limit", 0));

        JsonNode result = search(Map.of("query", CAPITAL_QUERY));

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("structuredContent")
                        .path("hits")
                        .get(0)
                        .path("id")
                        .asString())
                .isEqualTo("paris");
    }

    @Test
    void stopsServingWhenClosed() {
        server.close();

        serving.join();

        assertThat(serving).isCompleted();
    }

    @Test
    void stopsServingWhenTheInputEnds() {
        client.closeInput();

        serving.join();

        assertThat(serving).isCompleted();
    }

    @Test
    void cannotServeTwice() {
        assertThatThrownBy(() -> server.serve(client.serverInput(), client.serverOutput()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void staysUnstartedWhenStandardInputWasAlreadyServed() {
        Ladr4jMcpServer.STDIN_SERVED.set(true);
        try (var other = Ladr4jMcpServer.of(retriever)) {
            for (int attempt = 0; attempt < 2; attempt++) {
                assertThatThrownBy(other::serveStdio)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage(Messages.get("stdin-served"));
            }
        } finally {
            Ladr4jMcpServer.STDIN_SERVED.set(false);
        }
    }

    @Test
    void rejectsAnInconsistentConfig() {
        var defaults = Ladr4jMcpServer.Config.defaults();
        assertThatThrownBy(() -> defaults.withDefaultLimit(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> defaults.withMaxLimit(defaults.defaultLimit() - 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> defaults.withName(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    private JsonNode search(Map<String, Object> arguments) {
        return client.call("tools/call", Map.of("name", SEARCH, "arguments", arguments));
    }

    /** A minimal JSON-RPC client over a pair of pipes: what an agent does through a process's standard streams. */
    private static final class Client implements AutoCloseable {

        private final PipedInputStream serverInput = new PipedInputStream(BUFFER_SIZE);
        private final PipedOutputStream toServer;
        private final PipedOutputStream serverOutput = new PipedOutputStream();
        private final BufferedReader fromServer;
        private int nextId = 1;

        Client() throws IOException {
            toServer = new PipedOutputStream(serverInput);
            fromServer = new BufferedReader(
                    new InputStreamReader(new PipedInputStream(serverOutput, BUFFER_SIZE), StandardCharsets.UTF_8));
        }

        InputStream serverInput() {
            return serverInput;
        }

        OutputStream serverOutput() {
            return serverOutput;
        }

        void initialize() {
            call(
                    "initialize",
                    Map.of(
                            "protocolVersion",
                            PROTOCOL_VERSION,
                            "capabilities",
                            Map.of(),
                            "clientInfo",
                            Map.of("name", "test", "version", "0")));
            send(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        }

        JsonNode call(String method, Map<String, Object> params) {
            int id = nextId++;
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("jsonrpc", "2.0");
            request.put("id", id);
            request.put("method", method);
            request.put("params", params);
            send(request);
            return readResult(id);
        }

        private void send(Map<String, Object> message) {
            try {
                toServer.write((JSON.writeValueAsString(message) + "\n").getBytes(StandardCharsets.UTF_8));
                toServer.flush();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private JsonNode readResult(int id) {
            try {
                String line;
                while ((line = readLine()) != null) {
                    JsonNode message = JSON.readTree(line);
                    if (message.path("id").asInt(-1) == id) {
                        return message.path("result");
                    }
                }
                throw new IllegalStateException("the server closed its output before answering");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** Reads a line, failing instead of blocking forever when the server never answers. */
        private String readLine() throws IOException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(READ_TIMEOUT_MILLIS);
            while (!fromServer.ready()) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("the server did not answer in time");
                }
                Thread.onSpinWait();
            }
            return fromServer.readLine();
        }

        void closeInput() {
            try {
                toServer.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            try {
                toServer.close();
                serverOutput.close();
                fromServer.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
