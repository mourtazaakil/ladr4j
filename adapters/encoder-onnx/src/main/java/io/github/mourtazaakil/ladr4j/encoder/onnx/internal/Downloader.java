/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;

/** Downloads a file and publishes it only if its SHA-256 matches the expected value. */
public final class Downloader {

    private static final String DIGEST_ALGORITHM = "SHA-256";
    private static final String TEMPORARY_SUFFIX = ".part";
    private static final String TEMPORARY_SEPARATOR = ".";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(5);
    private static final int HTTP_OK = 200;

    private Downloader() {}

    /**
     * Downloads {@code source} to {@code target}.
     *
     * <p>The content is written to a temporary file in the directory of {@code target}, hashed while it is written, and
     * moved atomically to {@code target} once the hash matches. On any failure the temporary file is deleted and
     * {@code target} is not created, so a file at {@code target} is always complete and verified. Redirects are followed
     * and the JVM's default proxy selector is honored. The server must answer within a request timeout; a body that
     * stalls after the headers is not covered by it.
     *
     * @param source the URL to download
     * @param target the file to create; its directory is created if absent
     * @param expectedSha256 the expected SHA-256 of the content, in hexadecimal, case-insensitive
     * @throws UncheckedIOException if the transfer fails, the server does not answer {@code 200}, or the checksum
     *     differs
     */
    public static void download(URI source, Path target, String expectedSha256) {
        var request =
                HttpRequest.newBuilder(source).timeout(REQUEST_TIMEOUT).GET().build();
        try (HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(CONNECT_TIMEOUT)
                .build()) {
            Files.createDirectories(target.toAbsolutePath().getParent());
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != HTTP_OK) {
                    throw new IOException("GET " + source + " answered HTTP " + response.statusCode());
                }
                publish(body, source, target, expectedSha256);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new InterruptedIOException("interrupted while downloading " + source));
        }
    }

    /** Writes the body to a temporary file next to the target, then moves it there if its hash matches. */
    private static void publish(InputStream body, URI source, Path target, String expectedSha256) throws IOException {
        Path temporary = Files.createTempFile(
                target.toAbsolutePath().getParent(), target.getFileName() + TEMPORARY_SEPARATOR, TEMPORARY_SUFFIX);
        try {
            MessageDigest digest = newDigest();
            try (InputStream hashed = new DigestInputStream(body, digest)) {
                Files.copy(hashed, temporary, StandardCopyOption.REPLACE_EXISTING);
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(expectedSha256.toLowerCase(Locale.ROOT))) {
                throw new IOException(
                        "checksum mismatch for " + source + ": expected " + expectedSha256 + " but was " + actual);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            deleteQuietly(temporary);
        }
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance(DIGEST_ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(DIGEST_ALGORITHM + " is required of every Java platform implementation", e);
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // A leftover temporary file cannot be handled any better, and the original failure matters more.
        }
    }
}
