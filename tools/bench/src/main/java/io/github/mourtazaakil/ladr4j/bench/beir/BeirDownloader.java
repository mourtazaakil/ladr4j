/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.ProxySelector;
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
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jspecify.annotations.Nullable;

/**
 * Downloads a BEIR dataset archive, verifies it and unzips it into a cache directory.
 *
 * <p>Nothing is left in the cache unless the whole operation succeeds: the archive is downloaded to a temporary file,
 * verified, extracted into a temporary directory, and that directory is moved atomically to its final name.
 */
final class BeirDownloader {

    static final URI DEFAULT_BASE_URI =
            URI.create("https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/");

    private static final Pattern DATASET_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final String ARCHIVE_EXTENSION = ".zip";
    private static final String TEMPORARY_SUFFIX = ".part";
    // Names the incomplete copy apart from the extracted directory, which has the same name in the staging directory.
    private static final String INCOMPLETE_SUFFIX = ".incomplete";
    private static final String CHECKSUM_ALGORITHM = "MD5";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(30);
    private static final int HTTP_OK = 200;

    private final URI baseUri;

    /**
     * Creates a downloader.
     *
     * @param baseUri the URI of the directory that holds the archives, ending with a slash
     */
    BeirDownloader(URI baseUri) {
        this.baseUri = Objects.requireNonNull(baseUri, "baseUri");
    }

    /**
     * Makes a dataset available in a cache directory, downloading it unless its corpus and queries are already there.
     *
     * @param name the name of the dataset, which is also the name of its archive and of the directory it contains
     * @param cacheDirectory the directory that holds downloaded datasets; created if it does not exist
     * @param expectedMd5 the lowercase hexadecimal MD5 of the archive, or {@code null} to skip the verification
     * @return the directory of the dataset, {@code cacheDirectory/name}
     * @throws IllegalArgumentException if the name is not a plain dataset name, the checksum does not match, or the
     *     archive is malformed or contains an entry that would be extracted outside the target directory
     * @throws UncheckedIOException if the download or the extraction fails
     */
    Path download(String name, Path cacheDirectory, @Nullable String expectedMd5) {
        Objects.requireNonNull(cacheDirectory, "cacheDirectory");
        if (!DATASET_NAME.matcher(Objects.requireNonNull(name, "name")).matches()) {
            throw new IllegalArgumentException("not a dataset name: " + name);
        }
        var target = cacheDirectory.resolve(name);
        try {
            Files.createDirectories(cacheDirectory);
            if (Files.isRegularFile(target.resolve(BeirDataset.CORPUS_FILE))
                    && Files.isRegularFile(target.resolve(BeirDataset.QUERIES_FILE))) {
                return target;
            }
            var archive = Files.createTempFile(cacheDirectory, name, TEMPORARY_SUFFIX);
            try {
                fetch(baseUri.resolve(name + ARCHIVE_EXTENSION), archive);
                if (expectedMd5 != null) {
                    verify(archive, expectedMd5);
                }
                extract(archive, name, target);
            } finally {
                Files.deleteIfExists(archive);
            }
            return target;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot download dataset " + name, e);
        }
    }

    private void fetch(URI uri, Path destination) throws IOException {
        var request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build();
        try (var client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .proxy(ProxySelector.getDefault())
                .build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofFile(destination));
            if (response.statusCode() != HTTP_OK) {
                throw new IOException("GET " + uri + " answered HTTP " + response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while downloading " + uri, e);
        }
    }

    private static void verify(Path archive, String expectedMd5) throws IOException {
        var actual = checksum(archive);
        if (!actual.equalsIgnoreCase(expectedMd5)) {
            throw new IllegalArgumentException("the archive has MD5 checksum " + actual + ", expected " + expectedMd5);
        }
    }

    private static String checksum(Path file) throws IOException {
        try (var in =
                new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance(CHECKSUM_ALGORITHM))) {
            in.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform must provide MD5.
            throw new IllegalStateException(e);
        }
    }

    private static void extract(Path archive, String name, Path target) throws IOException {
        var staging = Files.createTempDirectory(target.getParent(), name + TEMPORARY_SUFFIX);
        try {
            unzip(archive, staging);
            var extracted = staging.resolve(name);
            if (!Files.isDirectory(extracted)) {
                throw new IllegalArgumentException("the archive has no top-level directory " + name);
            }
            // An incomplete copy left by an earlier run is moved aside, then deleted with the staging directory: a
            // directory can only replace an empty one.
            if (Files.exists(target)) {
                Files.move(target, staging.resolve(name + INCOMPLETE_SUFFIX), StandardCopyOption.ATOMIC_MOVE);
            }
            Files.move(extracted, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            deleteRecursively(staging);
        }
    }

    private static void unzip(Path archive, Path destination) throws IOException {
        var root = destination.toAbsolutePath().normalize();
        try (var zip = new ZipFile(archive.toFile())) {
            for (var entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                var path = root.resolve(entry.getName()).normalize();
                if (!path.startsWith(root)) {
                    throw new IllegalArgumentException(
                            "the archive entry " + entry.getName() + " is outside the target directory");
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(path);
                } else {
                    Files.createDirectories(path.getParent());
                    try (InputStream in = zip.getInputStream(entry)) {
                        Files.copy(in, path);
                    }
                }
            }
        }
    }

    private static void deleteRecursively(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            for (var path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) {
                Files.delete(path);
            }
        }
    }
}
