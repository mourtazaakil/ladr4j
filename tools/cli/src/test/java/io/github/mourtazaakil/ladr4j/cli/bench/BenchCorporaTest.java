/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BenchCorporaTest {

    @TempDir
    Path cache;

    @Test
    void deletesACorpusDirectoryUnderTheCorporaDirectory() throws IOException {
        Path corpora = Files.createDirectory(cache.resolve("corpora"));
        Path corpus = Files.createDirectory(corpora.resolve("scifact-model-32"));
        Files.write(corpus.resolve("segment"), new byte[1]);

        BenchCorpora.delete(corpora, corpus);

        assertThat(corpus).doesNotExist();
        assertThat(corpora).exists();
    }

    @Test
    void refusesAnyOtherDirectory() throws IOException {
        Path corpora = Files.createDirectory(cache.resolve("corpora"));
        Path other = Files.createDirectory(cache.resolve("datasets"));
        Path nested = Files.createDirectories(corpora.resolve("a").resolve("b"));

        assertThatThrownBy(() -> BenchCorpora.delete(corpora, other)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BenchCorpora.delete(corpora, corpora)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BenchCorpora.delete(corpora, nested)).isInstanceOf(IllegalArgumentException.class);
        assertThat(other).exists();
        assertThat(nested).exists();
    }

    @Test
    void theTwoCorporaOfARunNeverShareADirectoryNorCollideWithOlderCorpora() {
        String stem = "scifact-model";

        String graph = BenchCorpus.DEFAULT.directoryName(stem, 32);
        String hnsw = BenchCorpus.HNSW.directoryName(stem, 32);

        assertThat(graph).isEqualTo("scifact-model-32-graph");
        assertThat(hnsw).isEqualTo("scifact-model-hnsw");
        assertThat(graph).isNotEqualTo(hnsw).isNotEqualTo(stem + "-32");
        assertThat(BenchCorpus.DEFAULT.directoryName(stem, 16)).isNotEqualTo(graph);
        assertThat(BenchCorpus.HNSW.directoryName(stem, 16)).isEqualTo(hnsw);
    }

    @Test
    void everyCorpusHasItsOwnLabel() {
        assertThat(Arrays.stream(BenchCorpus.values()).map(BenchCorpus::label))
                .doesNotContainNull()
                .doesNotHaveDuplicates()
                .allMatch(label -> !label.isBlank());
    }

    @Test
    void everyStrategyRunsOnTheCorpusThatHoldsItsIndex() {
        assertThat(BenchCorpus.of(RetrieverStrategy.HNSW_DENSE)).isEqualTo(BenchCorpus.HNSW);
        assertThat(BenchCorpus.of(RetrieverStrategy.RRF_HYBRID)).isEqualTo(BenchCorpus.HNSW);
        assertThat(BenchCorpus.of(RetrieverStrategy.BM25)).isEqualTo(BenchCorpus.DEFAULT);
        assertThat(BenchCorpus.of(RetrieverStrategy.EXACT_DENSE)).isEqualTo(BenchCorpus.DEFAULT);
        assertThat(BenchCorpus.of(RetrieverStrategy.PROACTIVE_LADR)).isEqualTo(BenchCorpus.DEFAULT);
        assertThat(BenchCorpus.of(RetrieverStrategy.ADAPTIVE_LADR)).isEqualTo(BenchCorpus.DEFAULT);
    }

    @Test
    void aSelectionOfMethodsNeedsOnlyTheCorporaOfThoseMethods() {
        assertThat(BenchCorpus.needed(Set.of(RetrieverStrategy.HNSW_DENSE, RetrieverStrategy.RRF_HYBRID)))
                .containsExactly(BenchCorpus.HNSW);
        assertThat(BenchCorpus.needed(Set.of(RetrieverStrategy.BM25, RetrieverStrategy.ADAPTIVE_LADR)))
                .containsExactly(BenchCorpus.DEFAULT);
        assertThat(BenchCorpus.needed(Set.of(RetrieverStrategy.BM25, RetrieverStrategy.RRF_HYBRID)))
                .containsExactlyInAnyOrder(BenchCorpus.values());
        assertThat(BenchCorpus.needed(Set.of())).isEmpty();
    }
}
