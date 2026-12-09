/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.langchain4j;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * An {@link Encoder} backed by a LangChain4j {@link EmbeddingModel}.
 *
 * <p>LangChain4j does not say whether a model returns unit-length vectors, and a corpus must compare vectors with the
 * right function, so the similarity is a parameter. It defaults to {@link #DEFAULT_SIMILARITY}, which is
 * correct for every model. Pass {@link VectorSimilarityFunction#DOT_PRODUCT} only if the model normalizes its output:
 * it is faster, and equivalent to cosine on unit vectors.
 *
 * <p>The model embeds queries and passages alike; to use a model that expects prefixes, wrap it or implement
 * {@link Encoder} directly. The dimension is read once, when the encoder is created, which may cost one embedding call.
 * The encoder is thread-safe if the model is. The model stays owned by the caller.
 */
public final class Langchain4jEncoder implements Encoder {

    /**
     * The similarity used when none is given: {@link VectorSimilarityFunction#COSINE}, which is correct whether or not
     * the model normalizes its vectors.
     */
    public static final VectorSimilarityFunction DEFAULT_SIMILARITY = VectorSimilarityFunction.COSINE;

    private final EmbeddingModel model;
    private final VectorSimilarityFunction similarity;
    private final int dimension;

    private Langchain4jEncoder(EmbeddingModel model, VectorSimilarityFunction similarity) {
        this.model = model;
        this.similarity = similarity;
        this.dimension = model.dimension();
    }

    /**
     * Creates an encoder that compares vectors with {@link #DEFAULT_SIMILARITY}.
     *
     * @param model the embedding model
     * @return the encoder
     */
    public static Langchain4jEncoder of(EmbeddingModel model) {
        return of(model, DEFAULT_SIMILARITY);
    }

    /**
     * Creates an encoder.
     *
     * @param model the embedding model
     * @param similarity the function that compares the model's vectors; {@link VectorSimilarityFunction#DOT_PRODUCT}
     *     requires unit-length vectors
     * @return the encoder
     */
    public static Langchain4jEncoder of(EmbeddingModel model, VectorSimilarityFunction similarity) {
        return new Langchain4jEncoder(
                Objects.requireNonNull(model, "model"), Objects.requireNonNull(similarity, "similarity"));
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
        return model.embed(query).content().vector();
    }

    @Override
    public List<float[]> encodePassages(List<String> passages) {
        List<TextSegment> segments = passages.stream().map(TextSegment::from).toList();
        return model.embedAll(segments).content().stream()
                .map(Embedding::vector)
                .toList();
    }
}
