/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.mourtazaakil.ladr4j.encoder.onnx.Pooling;
import java.nio.FloatBuffer;
import org.junit.jupiter.api.Test;

class EmbeddingsTest {

    private static final float TOLERANCE = 1e-6f;

    // One batch of two texts, three token positions, two components. The second text ends with one padding token.
    private static final FloatBuffer HIDDEN = FloatBuffer.wrap(new float[] {
        1, 2, /* */ 3, 4, /* */ 5, 6, //
        10, 20, /* */ 30, 40, /* */ 999, 999
    });
    private static final long[] MASK = {1, 1, 1, 1, 1, 0};

    @Test
    void meanPoolingAveragesRealTokensAndIgnoresPadding() {
        assertThat(Embeddings.pool(Pooling.MEAN, HIDDEN, MASK, 0, 3, 2)).containsExactly(3, 4);
        assertThat(Embeddings.pool(Pooling.MEAN, HIDDEN, MASK, 1, 3, 2)).containsExactly(20, 30);
    }

    @Test
    void clsPoolingTakesTheFirstTokenOfTheRequestedText() {
        assertThat(Embeddings.pool(Pooling.CLS, HIDDEN, MASK, 0, 3, 2)).containsExactly(1, 2);
        assertThat(Embeddings.pool(Pooling.CLS, HIDDEN, MASK, 1, 3, 2)).containsExactly(10, 20);
    }

    @Test
    void normalizationProducesUnitLength() {
        var vector = new float[] {3, 4};
        Embeddings.normalize(vector);
        assertThat(vector[0]).isCloseTo(0.6f, within(TOLERANCE));
        assertThat(vector[1]).isCloseTo(0.8f, within(TOLERANCE));
    }

    @Test
    void normalizationLeavesTheZeroVectorUnchanged() {
        var vector = new float[2];
        Embeddings.normalize(vector);
        assertThat(vector).containsExactly(0, 0);
    }
}
