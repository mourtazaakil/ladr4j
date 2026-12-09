/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.corpus;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import java.util.Map;

/**
 * A passage of text that a corpus indexes and a retriever returns.
 *
 * <p>The id identifies the document in its corpus: adding a document with an id that is already present replaces the
 * existing one. Metadata is stored with the document and can be used to filter results. In
 * retrieval-augmented generation, a document is usually a chunk of a larger source, and its metadata points back to
 * that source.
 *
 * @param id the identifier of the document in its corpus, not blank
 * @param text the text that is indexed for BM25 and encoded into a vector, not blank
 * @param metadata the key-value pairs stored with the document; keys are not blank; the map is copied and immutable
 */
public record Document(String id, String text, Map<String, String> metadata) {

    /**
     * Creates a document.
     *
     * @throws NullPointerException if an argument, a metadata key or a metadata value is {@code null}
     * @throws IllegalArgumentException if {@code id}, {@code text} or a metadata key is blank
     */
    public Document {
        Arguments.requireNonBlank(id, "id");
        Arguments.requireNonBlank(text, "text");
        metadata = Map.copyOf(metadata);
        metadata.keySet().forEach(key -> Arguments.requireNonBlank(key, "metadata key"));
    }

    /**
     * Creates a document without metadata.
     *
     * @param id the identifier of the document in its corpus, not blank
     * @param text the text that is indexed and encoded, not blank
     * @return the document
     */
    public static Document of(String id, String text) {
        return new Document(id, text, Map.of());
    }

    /**
     * Creates a document with metadata.
     *
     * @param id the identifier of the document in its corpus, not blank
     * @param text the text that is indexed and encoded, not blank
     * @param metadata the key-value pairs stored with the document
     * @return the document
     */
    public static Document of(String id, String text, Map<String, String> metadata) {
        return new Document(id, text, metadata);
    }
}
