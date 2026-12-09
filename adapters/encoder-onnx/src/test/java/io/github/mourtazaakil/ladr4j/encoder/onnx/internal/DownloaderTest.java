/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DownloaderTest {

    private static final byte[] CONTENT = "model bytes".getBytes(StandardCharsets.UTF_8);
    private static final String FILE = "/file";
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;

    @TempDir
    Path directory;

    private HttpServer server;
    private URI uri;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(FILE, exchange -> {
            exchange.sendResponseHeaders(OK, CONTENT.length);
            try (var body = exchange.getResponseBody()) {
                body.write(CONTENT);
            }
        });
        server.start();
        uri = URI.create("http://" + server.getAddress().getHostString() + ":"
                + server.getAddress().getPort() + FILE);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void publishesTheFileWhenTheChecksumMatches() throws IOException {
        var target = directory.resolve("cache").resolve("model.onnx");

        Downloader.download(uri, target, sha256(CONTENT));

        assertThat(target).hasBinaryContent(CONTENT);
        try (var files = Files.list(target.getParent())) {
            assertThat(files).containsExactly(target);
        }
    }

    @Test
    void leavesNoFileWhenTheChecksumDiffers() throws IOException {
        var target = directory.resolve("model.onnx");

        assertThatThrownBy(() -> Downloader.download(uri, target, sha256(new byte[] {1})))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("checksum");

        try (var files = Files.list(directory)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void leavesNoFileWhenTheServerAnswersAnError() throws IOException {
        server.removeContext(FILE);
        server.createContext(FILE, exchange -> exchange.sendResponseHeaders(NOT_FOUND, -1));
        var target = directory.resolve("model.onnx");

        assertThatThrownBy(() -> Downloader.download(uri, target, sha256(CONTENT)))
                .isInstanceOf(UncheckedIOException.class);

        try (var files = Files.list(directory)) {
            assertThat(files).isEmpty();
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
