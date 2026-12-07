/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A Model Context Protocol server that lets an agent search a ladr4j corpus.
 *
 * <p>The server offers one tool, {@code search}, backed by a {@link Retriever}. The tool takes a {@code query} and an
 * optional {@code limit}, and returns the matching passages as structured content ({@code {"hits": [{"id", "score",
 * "text", "metadata"}]}}) and as readable text. A bad argument is reported as a tool error, never as a failure of the
 * server.
 *
 * <p>{@link #serveStdio()} speaks the protocol over standard input and output, which is how desktop agents and IDEs
 * launch a local server. The server does not own the retriever or its corpus: close them after the server.
 *
 * <p>The SDK reads the input on a non-daemon thread of its own, which stays blocked in a read of standard input after
 * {@link #close()}. That thread would swallow the input of a later server, so standard input can be served once per
 * process: a second {@link #serveStdio()} in the same JVM fails. A program that serves standard input should end with
 * {@code System.exit} once {@link #serveStdio()} returned or the server was closed.
 *
 * <p>When the input reaches its end, the server waits for the calls still being answered, for at most
 * 30 seconds, then stops. Answers still pending after that time are dropped.
 *
 * <p>Instances are thread-safe. A server serves once: it cannot be started again after {@link #serveStdio()} returned
 * or {@link #close()} was called.
 */
public final class Ladr4jMcpServer implements AutoCloseable {

    // The SDK's reader thread stays blocked on System.in after close(), so System.in can be served only once.
    private static final AtomicBoolean STDIN_SERVED = new AtomicBoolean();

    /** The longest the server waits for pending answers once its input is exhausted. */
    private static final Duration PENDING_ANSWERS_TIMEOUT = Duration.ofSeconds(30);

    private final SearchTool searchTool;
    private final Config config;
    private final AtomicBoolean started = new AtomicBoolean();
    private final CountDownLatch stopped = new CountDownLatch(1);

    private Ladr4jMcpServer(Retriever retriever, Config config) {
        this.searchTool = new SearchTool(retriever, config);
        this.config = config;
    }

    /**
     * Creates a server with the default configuration.
     *
     * @param retriever the retriever that answers searches; it must be thread-safe, as every retriever of
     *     {@code ladr4j-core} is
     * @return the server
     * @throws NullPointerException if the retriever is {@code null}
     */
    public static Ladr4jMcpServer of(Retriever retriever) {
        return of(retriever, Config.defaults());
    }

    /**
     * Creates a server.
     *
     * @param retriever the retriever that answers searches; it must be thread-safe, as every retriever of
     *     {@code ladr4j-core} is
     * @param config the name, version and limits of the server
     * @return the server
     * @throws NullPointerException if an argument is {@code null}
     */
    public static Ladr4jMcpServer of(Retriever retriever, Config config) {
        return new Ladr4jMcpServer(
                Objects.requireNonNull(retriever, "retriever"), Objects.requireNonNull(config, "config"));
    }

    /**
     * Serves the protocol over standard input and output, until the input is closed or {@link #close()} is called.
     *
     * <p>The method blocks. Standard output carries the protocol, so while the server runs the process-wide
     * {@code System.out} is redirected to standard error: later uses of it cannot corrupt the channel. Code that
     * captured standard output earlier (a console log appender configured for standard output,
     * {@link java.io.FileDescriptor#out}, native code) still writes to the channel: configure loggers to write to
     * standard error. Standard input is read but never closed.
     *
     * <p>When the input reaches its end, the server waits until the calls in flight are answered, for at most 30
     * seconds, and returns at once when none is pending; answers still pending after that time are dropped.
     *
     * <p>Standard input can be served once per process, because the SDK's reader thread stays blocked on it after
     * {@link #close()}: end the program with {@code System.exit} once this method returned.
     *
     * @throws IllegalStateException if the server was already started or closed, or if standard input was already
     *     served by a server of this process
     */
    public void serveStdio() {
        if (started.get() || !STDIN_SERVED.compareAndSet(false, true)) {
            throw new IllegalStateException(alreadyStarted());
        }
        PrintStream channel = System.out;
        System.setOut(System.err);
        try {
            serve(System.in, channel);
        } finally {
            System.setOut(channel);
        }
    }

    void serve(InputStream input, OutputStream output) {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException(alreadyStarted());
        }
        McpSyncServer running = McpServer.sync(new StdioServerTransportProvider(
                        McpJsonDefaults.getMapper(),
                        new EndOfInputStream(input, this::endOfInput),
                        new FlushNotifyingOutputStream(output, searchTool::responseWritten)))
                .serverInfo(config.name(), config.version())
                .toolCall(searchTool.definition(), searchTool::call)
                .build();
        try {
            stopped.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            running.closeGracefully();
        }
    }

    // Lets the calls in flight answer before the SDK is told to stop; returns at once when none is pending.
    private void endOfInput() {
        searchTool.awaitIdle(PENDING_ANSWERS_TIMEOUT);
        stopped.countDown();
    }

    /**
     * Stops the server: {@link #serveStdio()} returns. Closing a server that is not serving, or already closed, has no
     * other effect than preventing it from starting.
     *
     * <p>Closing does not unblock the SDK's reader thread when the server served standard input: it stays blocked in a
     * read, so standard input cannot be served again in this process, and the program should end with
     * {@code System.exit}.
     */
    @Override
    public void close() {
        started.set(true);
        stopped.countDown();
    }

    private static String alreadyStarted() {
        return "The server was already started or closed, or standard input was already served by this process";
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
         * @throws NullPointerException if the name or the version is {@code null}
         * @throws IllegalArgumentException if the name or the version is blank, if {@code defaultLimit} is not
         *     strictly positive, or if {@code maxLimit} is smaller than {@code defaultLimit}
         */
        public Config {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(version, "version");
            if (name.isBlank()) {
                throw new IllegalArgumentException("name must not be blank");
            }
            if (version.isBlank()) {
                throw new IllegalArgumentException("version must not be blank");
            }
            if (defaultLimit < 1) {
                throw new IllegalArgumentException(
                        String.format(Locale.ROOT, "defaultLimit must be strictly positive, got %d", defaultLimit));
            }
            if (maxLimit < defaultLimit) {
                throw new IllegalArgumentException(String.format(
                        Locale.ROOT, "maxLimit must be at least defaultLimit (%d), got %d", defaultLimit, maxLimit));
            }
        }

        /**
         * Returns the default configuration: the name {@value #DEFAULT_NAME}, the version of this library (or
         * {@value #DEFAULT_VERSION} when it is not packaged), {@value #DEFAULT_LIMIT} passages by default and at most
         * {@value #DEFAULT_MAX_LIMIT}.
         *
         * @return the configuration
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
         * Returns a copy with another name.
         *
         * @param newName the name the server announces to clients
         * @return the new configuration
         */
        public Config withName(String newName) {
            return new Config(newName, version, defaultLimit, maxLimit);
        }

        /**
         * Returns a copy with another version.
         *
         * @param newVersion the version the server announces to clients
         * @return the new configuration
         */
        public Config withVersion(String newVersion) {
            return new Config(name, newVersion, defaultLimit, maxLimit);
        }

        /**
         * Returns a copy with another default limit.
         *
         * @param newDefaultLimit the number of passages returned when the agent gives no {@code limit}
         * @return the new configuration
         */
        public Config withDefaultLimit(int newDefaultLimit) {
            return new Config(name, version, newDefaultLimit, maxLimit);
        }

        /**
         * Returns a copy with another maximum limit.
         *
         * @param newMaxLimit the largest {@code limit} an agent may ask for
         * @return the new configuration
         */
        public Config withMaxLimit(int newMaxLimit) {
            return new Config(name, version, defaultLimit, newMaxLimit);
        }
    }
}
