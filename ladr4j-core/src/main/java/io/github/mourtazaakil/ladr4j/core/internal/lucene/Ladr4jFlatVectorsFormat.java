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
 * Stores float vectors as raw values, with no graph, so that indexing and merging do not build an HNSW index.
 *
 * <p>This is Lucene's {@link Lucene99FlatVectorsFormat}, which Lucene uses underneath its HNSW format but does not
 * register as a format of its own, under a name that Lucene can find again when it opens the index. Vectors are
 * memory-mapped and read through {@code LeafReader.getFloatVectorValues}, which is how ladr4j reads them.
 *
 * <p>Nothing searches a field stored this way through Lucene's {@code KnnVectorsReader}: its search methods do nothing,
 * so a {@code KnnFloatVectorQuery} over such a field finds no document. Exact search and graph exploration read the
 * vectors directly.
 *
 * <p>The name is written into every segment that uses this format, and Lucene looks it up by name, through the Java
 * service loader, whenever it reads the segment; it must therefore never change nor be reused, and the class must stay
 * registered as a service. If the layout of the vectors ever changes, add a new format under a new name and keep this
 * one, so that existing indexes remain readable.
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
