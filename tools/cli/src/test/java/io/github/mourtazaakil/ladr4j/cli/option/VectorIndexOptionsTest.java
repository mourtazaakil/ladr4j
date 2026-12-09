/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import java.util.List;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;

class VectorIndexOptionsTest {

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

    @Command(name = "test")
    private static final class Holder {
        @Mixin
        private final VectorIndexOptions options = new VectorIndexOptions();
    }

    private static Corpus.Config parse(String... arguments) {
        Holder holder = new Holder();
        new CommandLine(holder).setCaseInsensitiveEnumValuesAllowed(true).parseArgs(arguments);
        return holder.options.applyTo(Corpus.Config.of(ENCODER));
    }

    @Test
    void maintainsBothIndexesByDefaultSoThatEveryStrategyWorks() {
        assertThat(parse().vectorIndexes()).containsExactlyInAnyOrder(VectorIndex.values());
    }

    @Test
    void maintainsTheIndexesItIsGivenInAnyCase() {
        assertThat(parse("--vector-indexes", "neighbor_graph").vectorIndexes())
                .containsExactly(VectorIndex.NEIGHBOR_GRAPH);
        assertThat(parse("--vector-indexes=hnsw,NEIGHBOR_GRAPH").vectorIndexes())
                .containsExactlyInAnyOrder(VectorIndex.values());
    }
}
