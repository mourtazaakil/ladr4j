/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.corpus;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.util.ArrayList;
import java.util.List;

/** Encodes documents in batches and checks what the encoder returns. */
final class PassageVectors {

    private PassageVectors() {}

    /**
     * Returns one vector per document, in order.
     *
     * @throws IllegalStateException if the encoder returns vectors of the wrong number or dimension
     */
    static List<float[]> encode(Corpus.Config config, List<Document> documents) {
        Encoder encoder = config.encoder();
        int batchSize = config.encodingBatchSize();
        List<float[]> vectors = new ArrayList<>(documents.size());
        for (int start = 0; start < documents.size(); start += batchSize) {
            List<String> texts = documents.subList(start, Math.min(start + batchSize, documents.size())).stream()
                    .map(Document::text)
                    .toList();
            List<float[]> batch = encoder.encodePassages(texts);
            if (batch.size() != texts.size()) {
                throw new IllegalStateException(
                        "the encoder returned " + batch.size() + " vectors for " + texts.size() + " passages");
            }
            for (float[] vector : batch) {
                if (vector.length != encoder.dimension()) {
                    throw new IllegalStateException("the encoder returned a vector of dimension " + vector.length
                            + " instead of " + encoder.dimension());
                }
                vectors.add(vector);
            }
        }
        return vectors;
    }
}
