/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.file.Path;
import java.util.List;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** End-to-end tests; the first run downloads the model into the default cache. */
class OnnxEncoderTest {

    private static final int E5_SMALL_DIMENSION = 384;
    private static final float UNIT_TOLERANCE = 1e-4f;
    private static final String QUERY = "What is the capital of France?";
    private static final String RELEVANT = "Paris is the capital and largest city of France.";
    private static final String IRRELEVANT = "Mount Everest is the highest mountain above sea level.";

    private static OnnxEncoder encoder;

    @BeforeAll
    static void openEncoder() {
        encoder = OnnxEncoder.open(Model.MULTILINGUAL_E5_SMALL);
    }

    @AfterAll
    static void closeEncoder() {
        encoder.close();
    }

    @Test
    void producesUnitVectorsOfTheModelDimension() {
        var vector = encoder.encodeQuery(QUERY);

        assertThat(encoder.dimension()).isEqualTo(E5_SMALL_DIMENSION);
        assertThat(encoder.similarity()).isEqualTo(VectorSimilarityFunction.DOT_PRODUCT);
        assertThat(vector).hasSize(E5_SMALL_DIMENSION);
        assertThat(dot(vector, vector)).isCloseTo(1f, within(UNIT_TOLERANCE));
    }

    @Test
    void ranksTheRelevantPassageAboveTheIrrelevantOne() {
        var query = encoder.encodeQuery(QUERY);
        var passages = encoder.encodePassages(List.of(RELEVANT, IRRELEVANT));

        assertThat(passages).hasSize(2);
        assertThat(dot(query, passages.get(0))).isGreaterThan(dot(query, passages.get(1)));
    }

    @Test
    void keepsPassageOrderAcrossBatches() {
        var passages = List.of(RELEVANT, IRRELEVANT, RELEVANT);
        var model = Model.MULTILINGUAL_E5_SMALL;
        var cached = Path.of(System.getProperty("user.home"), ".cache", "ladr4j", "models")
                .resolve(model.repository())
                .resolve(model.revision());
        List<float[]> batched;
        try (var smallBatches = OnnxEncoder.open(cached, model.config().withBatchSize(2))) {
            batched = smallBatches.encodePassages(passages);
        }

        assertThat(batched).hasSize(passages.size());
        assertThat(dot(batched.get(0), batched.get(2))).isCloseTo(1f, within(UNIT_TOLERANCE));
        assertThat(dot(batched.get(0), batched.get(1))).isLessThan(1f - UNIT_TOLERANCE);
    }

    @Test
    void emptyInputGivesEmptyOutput() {
        assertThat(encoder.encodePassages(List.of())).isEmpty();
    }

    private static float dot(float[] a, float[] b) {
        float sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }
}
