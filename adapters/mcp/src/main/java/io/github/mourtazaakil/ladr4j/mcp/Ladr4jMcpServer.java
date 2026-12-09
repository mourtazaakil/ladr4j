/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A Model Context Protocol server that lets an agent search a ladr4j corpus.
 *
 * <p>The server offers one tool, {@code search}, which takes a {@code query} and an optional {@code limit} and returns
 * passages as structured content ({@code {"hits": [{"id", "score", "text", "metadata"}]}}) and as text; a bad argument
 * is a tool error. The retriever and its corpus stay owned by the caller: close them after the server.
 *
 * <p>Thread-safe. A server serves once and cannot be started again after it returned or was closed.
 */
public final class Ladr4jMcpServer implements AutoCloseable {

    // The SDK's reader thread stays blocked on System.in after close(), so System.in can be served only once.
    static final AtomicBoolean STDIN_SERVED = new AtomicBoolean();

    private final SearchTool searchTool;
    private final Config config;
    private final AtomicReference<State> state = new AtomicReference<>(State.NEW);
    private final CountDownLatch stopped = new CountDownLatch(1);

    private Ladr4jMcpServer(Retriever retriever, Config config) {
        this.searchTool = new SearchTool(retriever, config);
        this.config = config;
    }

    /**
     * Creates a server with {@link Config#defaults()}.
     *
     * @param retriever the retriever that answers searches, thread-safe
     * @return the server
     */
    public static Ladr4jMcpServer of(Retriever retriever) {
        return of(retriever, Config.defaults());
    }

    /**
     * Creates a server.
     *
     * @param retriever the retriever that answers searches, thread-safe
     * @param config the name, version and limits of the server
     * @return the server
     */
    public static Ladr4jMcpServer of(Retriever retriever, Config config) {
        return new Ladr4jMcpServer(
                Objects.requireNonNull(retriever, "retriever"), Objects.requireNonNull(config, "config"));
    }

    /**
     * Serves the protocol over standard input and output, blocking until the input ends or {@link #close()} is called.
     *
     * <p>While serving, {@code System.out} is redirected to standard error; loggers must write to standard error too.
     * Standard input can be served once per process, as the SDK's reader thread stays blocked on it: end the program
     * with {@code System.exit} after this method returns.
     *
     * @throws IllegalStateException if the server was already started or closed, or standard input was already served
     */
    public void serveStdio() {
        claim();
        if (!STDIN_SERVED.compareAndSet(false, true)) {
            // This server never started: it may still serve another stream, unless it was closed meanwhile.
            state.compareAndSet(State.STARTED, State.NEW);
            throw new IllegalStateException(Messages.get("stdin-served"));
        }
        PrintStream channel = System.out;
        System.setOut(System.err);
        try {
            await(buildOnStdin(channel));
        } finally {
            System.setOut(channel);
        }
    }

    void serve(InputStream input, OutputStream output) {
        claim();
        await(build(input, output));
    }

    private void claim() {
        if (!state.compareAndSet(State.NEW, State.STARTED)) {
            throw new IllegalStateException(Messages.get(state.get() == State.CLOSED ? "closed" : "already-started"));
        }
    }

    private McpSyncServer buildOnStdin(OutputStream channel) {
        try {
            return build(System.in, channel);
        } catch (RuntimeException e) {
            STDIN_SERVED.set(false);
            throw e;
        }
    }

    private McpSyncServer build(InputStream input, OutputStream output) {
        return McpServer.sync(new StdioServerTransportProvider(
                        McpJsonDefaults.getMapper(), new EndOfInputStream(input, stopped::countDown), output))
                .serverInfo(config.name(), config.version())
                .toolCall(searchTool.definition(), (exchange, request) -> searchTool.call(request))
                .build();
    }

    private void await(McpSyncServer running) {
        try {
            stopped.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            running.closeGracefully();
        }
    }

    /** Stops the server, so {@link #serveStdio()} returns; a server that is not serving can no longer start. */
    @Override
    public void close() {
        state.set(State.CLOSED);
        stopped.countDown();
    }

    private enum State {
        NEW,
        STARTED,
        CLOSED
    }

    /**
     * The configuration of a {@link Ladr4jMcpServer}.
     *
     * @param name the name the server announces to clients
     * @param version the version the server announces to clients
     * @param defaultLimit the number of passages returned when the agent gives no {@code limit}
     * @param maxLimit the largest {@code limit} an agent may ask for
     */
    public record Config(String name, String version, int defaultLimit, int maxLimit) {

        /** Default {@link #name()}. */
        public static final String DEFAULT_NAME = "ladr4j";

        /** Default {@link #version()} when the library does not know its own version. */
        public static final String DEFAULT_VERSION = "dev";

        /** Default {@link #defaultLimit()}. */
        public static final int DEFAULT_LIMIT = 5;

        /** Default {@link #maxLimit()}. */
        public static final int DEFAULT_MAX_LIMIT = 50;

        /**
         * Creates a configuration.
         *
         * @throws IllegalArgumentException if the name or version is blank, {@code defaultLimit} is not positive or
         *     {@code maxLimit} is below it
         */
        public Config {
            Arguments.requireNonBlank(name, "name");
            Arguments.requireNonBlank(version, "version");
            Arguments.requirePositive(defaultLimit, "defaultLimit");
            if (maxLimit < defaultLimit) {
                throw new IllegalArgumentException(
                        "maxLimit is " + maxLimit + ", expected at least defaultLimit " + defaultLimit);
            }
        }

        /**
         * Returns {@value #DEFAULT_NAME}, the library version (or {@value #DEFAULT_VERSION}), {@value #DEFAULT_LIMIT}
         * and {@value #DEFAULT_MAX_LIMIT}.
         *
         * @return the default configuration
         */
        public static Config defaults() {
            String libraryVersion = Ladr4jMcpServer.class.getPackage().getImplementationVersion();
            return new Config(
                    DEFAULT_NAME,
                    libraryVersion == null ? DEFAULT_VERSION : libraryVersion,
                    DEFAULT_LIMIT,
                    DEFAULT_MAX_LIMIT);
        }

        /**
         * Returns a copy with another {@code name}.
         *
         * @param name the new value
         * @return the copy
         */
        public Config withName(String name) {
            return new Config(name, version, defaultLimit, maxLimit);
        }

        /**
         * Returns a copy with another {@code version}.
         *
         * @param version the new value
         * @return the copy
         */
        public Config withVersion(String version) {
            return new Config(name, version, defaultLimit, maxLimit);
        }

        /**
         * Returns a copy with another {@code defaultLimit}.
         *
         * @param defaultLimit the new value
         * @return the copy
         */
        public Config withDefaultLimit(int defaultLimit) {
            return new Config(name, version, defaultLimit, maxLimit);
        }

        /**
         * Returns a copy with another {@code maxLimit}.
         *
         * @param maxLimit the new value
         * @return the copy
         */
        public Config withMaxLimit(int maxLimit) {
            return new Config(name, version, defaultLimit, maxLimit);
        }
    }
}
