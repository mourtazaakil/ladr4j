/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import io.github.mourtazaakil.ladr4j.encoder.onnx.Pooling;
import java.nio.FloatBuffer;

/** Turns the token vectors that a model produces into text vectors. Works on primitive arrays only. */
public final class Embeddings {

    private Embeddings() {}

    /**
     * Pools the token vectors of one text of a batch into one new vector.
     *
     * @param pooling how to combine the token vectors
     * @param hidden the batch's token vectors, flattened as item, token, component
     * @param attentionMask the batch's attention mask, flattened as item, token; {@code 0} marks padding
     * @param item the index of the text in the batch
     * @param sequenceLength the number of tokens per text, padding included
     * @param dimension the number of components of a token vector
     * @return the vector; zero for {@link Pooling#MEAN} if the text has no real token
     */
    public static float[] pool(
            Pooling pooling, FloatBuffer hidden, long[] attentionMask, int item, int sequenceLength, int dimension) {
        int firstToken = item * sequenceLength;
        return switch (pooling) {
            case CLS -> {
                var first = new float[dimension];
                hidden.get(firstToken * dimension, first);
                yield first;
            }
            case MEAN -> mean(hidden, attentionMask, firstToken, sequenceLength, dimension);
        };
    }

    /**
     * Scales a vector to unit Euclidean length, in place. A vector of length zero is left unchanged.
     *
     * @param vector the vector to normalize
     */
    public static void normalize(float[] vector) {
        double sumOfSquares = 0;
        for (float component : vector) {
            sumOfSquares += (double) component * component;
        }
        if (sumOfSquares == 0) {
            return;
        }
        float inverseNorm = (float) (1 / Math.sqrt(sumOfSquares));
        for (int i = 0; i < vector.length; i++) {
            vector[i] *= inverseNorm;
        }
    }

    private static float[] mean(
            FloatBuffer hidden, long[] attentionMask, int firstToken, int sequenceLength, int dimension) {
        float[] sum = new float[dimension];
        int realTokens = 0;
        for (int token = firstToken; token < firstToken + sequenceLength; token++) {
            if (attentionMask[token] == 0) {
                continue;
            }
            realTokens++;
            int offset = token * dimension;
            for (int component = 0; component < dimension; component++) {
                sum[component] += hidden.get(offset + component);
            }
        }
        if (realTokens > 0) {
            for (int component = 0; component < dimension; component++) {
                sum[component] /= realTokens;
            }
        }
        return sum;
    }
}
