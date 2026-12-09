/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;

class CorpusOptionsTest {

    private static final Encoder ENCODER = new Encoder() {
        @Override
        public int dimension() {
            return 1;
        }

        @Override
        public VectorSimilarityFunction similarity() {
            return VectorSimilarityFunction.DOT_PRODUCT;
        }

        @Override
        public float[] encodeQuery(String query) {
            return new float[] {1};
        }

        @Override
        public List<float[]> encodePassages(List<String> passages) {
            return passages.stream().map(passage -> new float[] {1}).toList();
        }
    };

    @TempDir
    Path directory;

    @Command(name = "test")
    private static final class Holder {
        @Mixin
        private final CorpusOptions options = new CorpusOptions();
    }

    private static CorpusOptions parse(Path corpus) {
        Holder holder = new Holder();
        new CommandLine(holder).parseArgs("--corpus", corpus.toString());
        return holder.options;
    }

    @Test
    void recognizesACorpusCreatedByTheLibrary() {
        Path corpus = directory.resolve("corpus");
        Corpus.open(corpus, Corpus.Config.of(ENCODER)).close();

        assertThat(parse(corpus).hasIndex()).isTrue();
    }

    @Test
    void doesNotTakeAMissingOrEmptyDirectoryForACorpus() throws IOException {
        Path empty = Files.createDirectory(directory.resolve("empty"));

        assertThat(parse(empty).hasIndex()).isFalse();
        assertThat(parse(directory.resolve("missing")).hasIndex()).isFalse();
        assertThat(empty).isEmptyDirectory();
    }
}
