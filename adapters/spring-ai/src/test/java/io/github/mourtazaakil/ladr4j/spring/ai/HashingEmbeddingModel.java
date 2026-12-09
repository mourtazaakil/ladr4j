/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai;

import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.util.List;
import java.util.stream.IntStream;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/** A Spring AI embedding model for tests that delegates to the {@link HashingEncoder}. */
public final class HashingEmbeddingModel implements EmbeddingModel {

    /** The dimension of the vectors. */
    public static final int DIMENSION = 64;

    private final HashingEncoder encoder = new HashingEncoder(DIMENSION, VectorSimilarityFunction.COSINE);

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<float[]> vectors = encoder.encodePassages(request.getInstructions());
        return new EmbeddingResponse(IntStream.range(0, vectors.size())
                .mapToObj(index -> new Embedding(vectors.get(index), index))
                .toList());
    }

    @Override
    public float[] embed(Document document) {
        return encoder.encodeQuery(document.getFormattedContent());
    }
}
