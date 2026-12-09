/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

/** Names of the Lucene fields of a corpus document. */
public final class Fields {

    /** The document id: indexed as a single term, stored. */
    public static final String ID = "id";

    /** The document text: analyzed for BM25, stored. */
    public static final String TEXT = "text";

    /** The document ordinal: a numeric doc value, used to reach the neighbor graph. */
    public static final String ORDINAL = "ordinal";

    /** The document vector: indexed for HNSW search and read for exact scoring. */
    public static final String VECTOR = "vector";

    /** Prefix of metadata fields: a metadata entry {@code key=value} is stored in the field {@code metadata.key}. */
    public static final String METADATA_PREFIX = "metadata.";

    private Fields() {}

    /**
     * Returns the field that holds a metadata entry.
     *
     * @param key the metadata key
     * @return the field name
     */
    public static String metadata(String key) {
        return METADATA_PREFIX + key;
    }
}
