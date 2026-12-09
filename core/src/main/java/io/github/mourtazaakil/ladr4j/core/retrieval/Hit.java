/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.util.Objects;

/**
 * A document returned by a {@link Retriever}, with its score.
 *
 * <p>Scores are comparable within one response only: their scale depends on the retriever (BM25, vector similarity, or
 * reciprocal rank fusion).
 *
 * @param document the document
 * @param score its score, higher is more relevant
 */
public record Hit(Document document, float score) {

    /**
     * Creates a hit.
     *
     * @throws NullPointerException if {@code document} is {@code null}
     */
    public Hit {
        Objects.requireNonNull(document, "document");
    }
}
