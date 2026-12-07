/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import java.io.IOException;
import java.util.List;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.jspecify.annotations.Nullable;

/**
 * Reads document vectors by ordinal and compares them to a target vector.
 *
 * <p>Vectors are read from Lucene's memory-mapped storage and compared with Lucene's SIMD-accelerated similarity
 * functions. A reader holds per-segment cursors and is therefore <em>not</em> thread-safe: each thread opens its own.
 */
public final class VectorReader {

    /** Score of an ordinal that has no live document, lower than any similarity. */
    public static final float NO_SCORE = Float.NEGATIVE_INFINITY;

    private final Snapshot snapshot;
    private final List<LeafReaderContext> leaves;
    private final @Nullable FloatVectorValues[] values;

    private VectorReader(Snapshot snapshot, List<LeafReaderContext> leaves, @Nullable FloatVectorValues[] values) {
        this.snapshot = snapshot;
        this.leaves = leaves;
        this.values = values;
    }

    static VectorReader of(Snapshot snapshot) throws IOException {
        List<LeafReaderContext> leaves = snapshot.reader().leaves();
        @Nullable FloatVectorValues[] values = new FloatVectorValues[leaves.size()];
        for (int index = 0; index < values.length; index++) {
            values[index] = leaves.get(index).reader().getFloatVectorValues(Fields.VECTOR);
        }
        return new VectorReader(snapshot, leaves, values);
    }

    /**
     * Compares the vector of a document to a target.
     *
     * @param ordinal the ordinal of the document
     * @param target the target vector
     * @return the similarity, higher is closer, or {@link #NO_SCORE} if the ordinal has no live document
     * @throws IOException if the vector cannot be read
     */
    public float score(int ordinal, float[] target) throws IOException {
        float[] vector = read(ordinal);
        return vector == null ? NO_SCORE : snapshot.similarity().compare(target, vector);
    }

    /**
     * Returns a copy of the vector of a document.
     *
     * @param ordinal the ordinal of the document
     * @return a copy of its vector, or {@code null} if the ordinal has no live document
     * @throws IOException if the vector cannot be read
     */
    public float @Nullable [] copy(int ordinal) throws IOException {
        float[] vector = read(ordinal);
        return vector == null ? null : vector.clone();
    }

    /**
     * Returns the similarity function of the corpus.
     *
     * @return the similarity function
     */
    public VectorSimilarityFunction similarity() {
        return snapshot.similarity();
    }

    // Returns Lucene's buffer, which the next read overwrites.
    private float @Nullable [] read(int ordinal) throws IOException {
        int doc = snapshot.doc(ordinal);
        if (doc == Snapshot.ABSENT) {
            return null;
        }
        int leafIndex = ReaderUtil.subIndex(doc, leaves);
        FloatVectorValues leafValues = values[leafIndex];
        int vectorIndex = snapshot.vectorIndex(doc);
        if (leafValues == null || vectorIndex == Snapshot.ABSENT) {
            return null;
        }
        return leafValues.vectorValue(vectorIndex);
    }
}
