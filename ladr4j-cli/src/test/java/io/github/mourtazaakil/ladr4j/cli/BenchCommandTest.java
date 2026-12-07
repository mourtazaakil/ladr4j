/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BenchCommandTest {

    @TempDir
    Path cache;

    @Test
    void deletesACorpusDirectoryUnderTheCorporaDirectory() throws IOException {
        Path corpora = Files.createDirectory(cache.resolve("corpora"));
        Path corpus = Files.createDirectory(corpora.resolve("scifact-model-32"));
        Files.write(corpus.resolve("segment"), new byte[1]);

        BenchCommand.deleteCorpus(corpora, corpus);

        assertThat(corpus).doesNotExist();
        assertThat(corpora).exists();
    }

    @Test
    void refusesAnyOtherDirectory() throws IOException {
        Path corpora = Files.createDirectory(cache.resolve("corpora"));
        Path other = Files.createDirectory(cache.resolve("datasets"));
        Path nested = Files.createDirectories(corpora.resolve("a").resolve("b"));

        assertThatThrownBy(() -> BenchCommand.deleteCorpus(corpora, other))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BenchCommand.deleteCorpus(corpora, corpora))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BenchCommand.deleteCorpus(corpora, nested))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(other).exists();
        assertThat(nested).exists();
    }
}
