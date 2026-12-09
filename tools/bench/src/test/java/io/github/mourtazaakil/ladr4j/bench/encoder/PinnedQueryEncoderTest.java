/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;

class PinnedQueryEncoderTest {

    private static final class CountingEncoder implements Encoder {

        final AtomicInteger queryCalls = new AtomicInteger();

        @Override
        public int dimension() {
            return 2;
        }

        @Override
        public VectorSimilarityFunction similarity() {
            return VectorSimilarityFunction.COSINE;
        }

        @Override
        public float[] encodeQuery(String query) {
            queryCalls.incrementAndGet();
            return new float[] {query.length(), 1f};
        }

        @Override
        public List<float[]> encodePassages(List<String> passages) {
            return passages.stream().map(p -> new float[] {p.length(), 0f}).toList();
        }
    }

    @Test
    void answersPinnedQueriesFromMemoryWithCopies() {
        CountingEncoder delegate = new CountingEncoder();
        PinnedQueryEncoder encoder = new PinnedQueryEncoder(delegate);
        encoder.pin(List.of("alpha", "alpha", "be"));
        assertThat(delegate.queryCalls).hasValue(2);

        float[] first = encoder.encodeQuery("alpha");
        first[0] = -1f;

        assertThat(encoder.encodeQuery("alpha")).containsExactly(5f, 1f);
        assertThat(delegate.queryCalls).hasValue(2);
    }

    @Test
    void delegatesWhatIsNotPinned() {
        CountingEncoder delegate = new CountingEncoder();
        PinnedQueryEncoder encoder = new PinnedQueryEncoder(delegate);

        assertThat(encoder.encodeQuery("gamma")).containsExactly(5f, 1f);
        assertThat(encoder.encodePassages(List.of("ab"))).singleElement().isEqualTo(new float[] {2f, 0f});
        assertThat(delegate.queryCalls).hasValue(1);
    }
}
