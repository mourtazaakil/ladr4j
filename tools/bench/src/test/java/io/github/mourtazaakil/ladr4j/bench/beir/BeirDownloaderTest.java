/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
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
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs the downloader against a local HTTP server that serves one archive. */
class BeirDownloaderTest {

    private static final String DATASET = "tiny";

    @TempDir
    Path workDirectory;

    private HttpServer server;
    private byte[] archive = new byte[0];
    private int status = 200;
    private BeirDownloader downloader;
    private Path cache;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(status, archive.length);
            try (var body = exchange.getResponseBody()) {
                body.write(archive);
            }
        });
        server.start();
        downloader = new BeirDownloader(
                URI.create("http://localhost:" + server.getAddress().getPort() + "/"));
        cache = workDirectory.resolve("cache");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void downloadsVerifiesAndExtractsTheDataset() throws IOException {
        archive = zip("tiny/corpus.jsonl", "{}");

        var directory = downloader.download(DATASET, cache, md5(archive));

        assertThat(directory).isEqualTo(cache.resolve(DATASET));
        assertThat(directory.resolve("corpus.jsonl")).hasContent("{}");
        assertThat(cacheContent()).containsExactly(DATASET);
    }

    @Test
    void reusesACompleteDatasetWithoutDownloading() throws IOException {
        var cached = cache.resolve(DATASET);
        Files.createDirectories(cached);
        Files.writeString(cached.resolve("corpus.jsonl"), "{}");
        Files.writeString(cached.resolve("queries.jsonl"), "{}");
        status = 500;

        assertThat(downloader.download(DATASET, cache, null)).isEqualTo(cached);
    }

    @Test
    void downloadsAgainWhenTheCachedDirectoryIsEmpty() throws IOException {
        Files.createDirectories(cache.resolve(DATASET));
        archive = zip("tiny/corpus.jsonl", "{}");

        var directory = downloader.download(DATASET, cache, null);

        assertThat(directory.resolve("corpus.jsonl")).hasContent("{}");
    }

    @Test
    void replacesAnIncompleteCachedDirectory() throws IOException {
        var cached = Files.createDirectories(cache.resolve(DATASET));
        Files.writeString(cached.resolve("corpus.jsonl"), "old");
        archive = zip("tiny/corpus.jsonl", "{}", "tiny/queries.jsonl", "{}");

        var directory = downloader.download(DATASET, cache, null);

        assertThat(directory.resolve("corpus.jsonl")).hasContent("{}");
        assertThat(directory.resolve("queries.jsonl")).hasContent("{}");
        assertThat(cacheContent()).containsExactly(DATASET);
    }

    @Test
    void leavesNothingInTheCacheWhenTheChecksumDoesNotMatch() throws IOException {
        archive = zip("tiny/corpus.jsonl", "{}");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> downloader.download(DATASET, cache, md5("other".getBytes(StandardCharsets.UTF_8))))
                .withMessageContaining("checksum");

        assertThat(cacheContent()).isEmpty();
    }

    @Test
    void rejectsArchiveEntriesThatEscapeTheTargetDirectory() throws IOException {
        archive = zip("tiny/corpus.jsonl", "{}", "../../escaped.txt", "evil");

        assertThatIllegalArgumentException().isThrownBy(() -> downloader.download(DATASET, cache, null));

        assertThat(cacheContent()).isEmpty();
        assertThat(workDirectory.resolve("escaped.txt")).doesNotExist();
    }

    @Test
    void failsWithoutLeavingFilesWhenTheServerAnswersAnError() throws IOException {
        status = 404;

        assertThatThrownBy(() -> downloader.download(DATASET, cache, null)).isInstanceOf(UncheckedIOException.class);

        assertThat(cacheContent()).isEmpty();
    }

    @Test
    void rejectsADatasetNameThatIsAPath() {
        assertThatIllegalArgumentException().isThrownBy(() -> downloader.download("../tiny", cache, null));
    }

    private List<String> cacheContent() throws IOException {
        try (Stream<Path> files = Files.list(cache)) {
            return files.map(path -> path.getFileName().toString()).toList();
        }
    }

    /** Builds an archive from alternating entry names and contents. */
    private static byte[] zip(String... namesAndContents) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < namesAndContents.length; i += 2) {
                zip.putNextEntry(new ZipEntry(namesAndContents[i]));
                zip.write(namesAndContents[i + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static String md5(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
