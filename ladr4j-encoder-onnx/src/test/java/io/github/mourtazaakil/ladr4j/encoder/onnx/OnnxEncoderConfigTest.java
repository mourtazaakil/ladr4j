/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OnnxEncoderConfigTest {

    private static final OnnxEncoder.Config VALID =
            new OnnxEncoder.Config(Pooling.MEAN, true, "q: ", "p: ", 128, 8, VectorSimilarityFunction.DOT_PRODUCT);

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveMaxTokens(int maxTokens) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> VALID.withMaxTokens(maxTokens))
                .withMessageContaining("maxTokens");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveBatchSize(int batchSize) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> VALID.withBatchSize(batchSize))
                .withMessageContaining("batchSize");
    }

    @Test
    void withMethodsChangeOnlyTheirComponent() {
        var changed = VALID.withPooling(Pooling.CLS).withNormalize(false).withBatchSize(2);

        assertThat(changed)
                .isEqualTo(new OnnxEncoder.Config(
                        Pooling.CLS, false, "q: ", "p: ", 128, 2, VectorSimilarityFunction.DOT_PRODUCT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MULTILINGUAL_E5_SMALL", "BGE_SMALL_EN_V1_5"})
    void presetsAreFullyPinned(String name) {
        var model = Model.valueOf(name);

        assertThat(model.revision()).matches("[0-9a-f]{40}");
        assertThat(model.modelSha256()).matches("[0-9a-f]{64}");
        assertThat(model.tokenizerSha256()).matches("[0-9a-f]{64}");
    }
}
