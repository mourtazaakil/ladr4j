/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.testing;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * A deterministic encoder for tests: each word of a text adds one to a bucket chosen by hashing the word, and the
 * vector is normalized. Texts that share words are close; no model is needed.
 */
public final class HashingEncoder implements Encoder {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");

    private final int dimension;
    private final VectorSimilarityFunction similarity;

    /** Creates an encoder of {@code dimension} components compared by dot product, which suits normalized vectors. */
    public HashingEncoder(int dimension) {
        this(dimension, VectorSimilarityFunction.DOT_PRODUCT);
    }

    /** Creates an encoder of {@code dimension} components compared with {@code similarity}. */
    public HashingEncoder(int dimension, VectorSimilarityFunction similarity) {
        this.dimension = dimension;
        this.similarity = similarity;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public VectorSimilarityFunction similarity() {
        return similarity;
    }

    @Override
    public float[] encodeQuery(String query) {
        return encode(query);
    }

    @Override
    public List<float[]> encodePassages(List<String> passages) {
        return passages.stream().map(this::encode).toList();
    }

    private float[] encode(String text) {
        float[] vector = new float[dimension];
        Matcher words = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (words.find()) {
            vector[Math.floorMod(words.group().hashCode(), dimension)] += 1;
        }
        double norm = 0;
        for (float component : vector) {
            norm += component * component;
        }
        float scale = (float) (1 / Math.sqrt(norm));
        for (int index = 0; index < dimension; index++) {
            vector[index] *= scale;
        }
        return vector;
    }
}
