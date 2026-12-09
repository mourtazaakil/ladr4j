/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BenchRetrieversTest {

    private static final int ENCODING_DIMENSION = 8;

    @TempDir
    Path cache;

    @Test
    void valuesBelowTheLimitMergeIntoOnePointAtTheLimit() {
        assertThat(BenchRetrievers.effective(List.of(10, 50, 100, 200), 100)).containsExactly(100, 200);
    }

    @Test
    void valuesAboveTheLimitAreKept() {
        assertThat(BenchRetrievers.effective(BenchRetrievers.HNSW_CANDIDATE_COUNTS, 1))
                .containsExactlyElementsOf(BenchRetrievers.HNSW_CANDIDATE_COUNTS);
    }

    @Test
    void everyMethodIsComparedOnItsOwnCorpusAndAnswersTheSameQuery() {
        Encoder encoder = new HashingEncoder(ENCODING_DIMENSION);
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
