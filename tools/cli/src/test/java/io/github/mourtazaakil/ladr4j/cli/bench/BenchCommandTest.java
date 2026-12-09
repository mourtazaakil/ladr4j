/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.lucene.index.VectorSimilarityFunction;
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

    @Test
    void everyMethodIsComparedOnItsOwnCorpusAndAnswersTheSameQuery() {
        Encoder encoder = new Encoder() {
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
        Map<BenchCorpus, Corpus> corpora = new EnumMap<>(BenchCorpus.class);
        try {
            for (BenchCorpus kind : BenchCorpus.values()) {
                Corpus corpus = Corpus.open(
                        cache.resolve(kind.name()), Corpus.Config.of(encoder).withVectorIndexes(kind.index()));
                corpus.add(List.of(Document.of("a", "paris capital france"), Document.of("b", "everest mountain")));
                corpus.commit();
                corpora.put(kind, corpus);
            }

            Map<String, Retriever> compared = BenchRetrievers.defaults(corpora, EnumSet.allOf(RetrieverStrategy.class));
            Map<String, Retriever> sweep = BenchRetrievers.sweep(corpora, 10, EnumSet.allOf(RetrieverStrategy.class));

            assertThat(compared)
                    .containsOnlyKeys(Arrays.stream(RetrieverStrategy.values())
                            .map(RetrieverStrategy::label)
                            .toArray(String[]::new));
            assertThat(sweep).containsKeys(RetrieverStrategy.BM25.label(), RetrieverStrategy.EXACT_DENSE.label());
            assertThat(sweep.keySet()).anyMatch(label -> label.startsWith(RetrieverStrategy.HNSW_DENSE.label()));
            Map<String, Retriever> hnswOnly =
                    BenchRetrievers.defaults(corpora, EnumSet.of(RetrieverStrategy.HNSW_DENSE));
            assertThat(hnswOnly).containsOnlyKeys(RetrieverStrategy.HNSW_DENSE.label());
            assertThat(BenchRetrievers.sweep(corpora, 10, EnumSet.of(RetrieverStrategy.BM25)))
                    .containsOnlyKeys(RetrieverStrategy.BM25.label());
            // Each retriever must actually run on the corpus it was given (a wrong corpus fails or finds nothing).
            Request request = Request.of("paris", 1);
            compared.forEach((label, retriever) ->
                    assertThat(retriever.retrieve(request).hits()).as(label).isNotEmpty());
            sweep.forEach((label, retriever) ->
                    assertThat(retriever.retrieve(request).hits()).as(label).isNotEmpty());
        } finally {
            corpora.values().forEach(Corpus::close);
        }
    }
}
