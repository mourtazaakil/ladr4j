/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import java.io.IOException;
import org.apache.lucene.codecs.hnsw.FlatVectorScorerUtil;
import org.apache.lucene.codecs.hnsw.FlatVectorsFormat;
import org.apache.lucene.codecs.hnsw.FlatVectorsReader;
import org.apache.lucene.codecs.hnsw.FlatVectorsWriter;
import org.apache.lucene.codecs.lucene99.Lucene99FlatVectorsFormat;
import org.apache.lucene.index.SegmentReadState;
import org.apache.lucene.index.SegmentWriteState;

/**
 * Lucene's {@link Lucene99FlatVectorsFormat} registered under a name of its own: raw vectors, no HNSW graph, no KNN
 * search.
 *
 * <p>Segments record the name and Lucene finds the format by it through the service loader, so the name must never
 * change nor be reused; a new layout needs a new format.
 */
public final class Ladr4jFlatVectorsFormat extends FlatVectorsFormat {

    /**
     * The name of this format in the index: ladr4j, the flat layout, and the major Lucene version whose
     * {@link Lucene99FlatVectorsFormat} defines it.
     */
    public static final String NAME = "Ladr4jFlat10";

    private final Lucene99FlatVectorsFormat delegate =
            new Lucene99FlatVectorsFormat(FlatVectorScorerUtil.getLucene99FlatVectorsScorer());

    /** Creates the format; called by the service loader, and by {@link Ladr4jCodec}. */
    public Ladr4jFlatVectorsFormat() {
        super(NAME);
    }

    @Override
    public FlatVectorsWriter fieldsWriter(SegmentWriteState state) throws IOException {
        return delegate.fieldsWriter(state);
    }

    @Override
    public FlatVectorsReader fieldsReader(SegmentReadState state) throws IOException {
        return delegate.fieldsReader(state);
    }

    @Override
    public int getMaxDimensions(String fieldName) {
        return delegate.getMaxDimensions(fieldName);
    }
}
