/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import org.apache.lucene.codecs.KnnVectorsFormat;
import org.apache.lucene.codecs.lucene104.Lucene104Codec;

/**
 * Lucene's default codec, except that vectors without HNSW use the {@linkplain Ladr4jFlatVectorsFormat flat format}.
 *
 * <p>Segments record the name {@code Lucene104}, so Lucene's own codec reads them back.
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
