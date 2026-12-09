/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import org.apache.lucene.codecs.KnnVectorsFormat;
import org.apache.lucene.codecs.lucene104.Lucene104Codec;

/**
 * Lucene's default codec, except that vectors may be stored flat, with no HNSW graph.
 *
 * <p>With HNSW, the format of a vector field is exactly the one Lucene's default codec chooses, so that the index is
 * the same as without this class. Without it, vectors use the {@linkplain Ladr4jFlatVectorsFormat flat format}.
 *
 * <p>The codec is written to a segment under the name of its superclass, {@code Lucene104}, and is read back by Lucene's
 * own codec, which finds the format of each field by the name recorded for it. Only that format needs to be registered
 * as a service; see {@link Ladr4jFlatVectorsFormat}.
 */
public final class Ladr4jCodec extends Lucene104Codec {

    private final boolean hnsw;
    private final KnnVectorsFormat flat = new Ladr4jFlatVectorsFormat();

    /**
     * Creates the codec.
     *
     * @param hnsw whether vectors are stored with an HNSW graph
     */
    public Ladr4jCodec(boolean hnsw) {
        this.hnsw = hnsw;
    }

    @Override
    public KnnVectorsFormat getKnnVectorsFormatForField(String field) {
        return hnsw ? super.getKnnVectorsFormatForField(field) : flat;
    }
}
