/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.apache.lucene.codecs.hnsw.FlatVectorScorerUtil;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.util.hnsw.RandomVectorScorer;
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
    private final @Nullable FloatVectorValues[] values;

    private VectorReader(Snapshot snapshot, @Nullable FloatVectorValues[] values) {
        this.snapshot = snapshot;
        this.values = values;
    }

    static VectorReader of(Snapshot snapshot) throws IOException {
        List<LeafReaderContext> leaves = snapshot.reader().leaves();
        @Nullable FloatVectorValues[] values = new FloatVectorValues[leaves.size()];
        for (int index = 0; index < values.length; index++) {
            values[index] = leaves.get(index).reader().getFloatVectorValues(Fields.VECTOR);
        }
        return new VectorReader(snapshot, values);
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
     * Opens a scorer that compares many documents at once to a target.
     *
     * @param target the target vector, which must not be modified while the scorer is in use
     * @return the scorer, which shares this reader's cursors and is therefore bound to its thread
     */
    public BulkScorer bulkScorer(float[] target) {
        return new BulkScorer(target);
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
        FloatVectorValues leafValues = values[snapshot.leafIndex(doc)];
        int vectorIndex = snapshot.vectorIndex(doc);
        if (leafValues == null || vectorIndex == Snapshot.ABSENT) {
            return null;
        }
        return leafValues.vectorValue(vectorIndex);
    }

    /**
     * Compares batches of documents to one target vector.
     *
     * <p>A batch is scored segment by segment through Lucene's bulk scoring, which issues the memory accesses of a
     * whole segment's batch together instead of waiting on each vector in turn. The scores are those of
     * {@link VectorSimilarityFunction#compare}.
     */
    public final class BulkScorer {

        private final float[] target;
        private final @Nullable RandomVectorScorer[] scorers = new RandomVectorScorer[values.length];
        private final boolean[] present = new boolean[values.length];
        private int[] leafOf = new int[0];
        private int[] vectorIndexOf = new int[0];
        private int[] batchNodes = new int[0];
        private int[] batchPositions = new int[0];
        private float[] batchScores = new float[0];

        private BulkScorer(float[] target) {
            this.target = target;
        }

        /**
         * Compares documents to the target.
         *
         * @param ordinals the ordinals of the documents
         * @param count the number of ordinals to score, from the start of the array
         * @param scores receives the similarity of each ordinal at the same position, or {@link #NO_SCORE} if the
         *     ordinal has no live document
         * @throws IOException if a vector cannot be read
         */
        public void score(int[] ordinals, int count, float[] scores) throws IOException {
            ensureCapacity(count);
            Arrays.fill(present, false);
            for (int position = 0; position < count; position++) {
                int doc = snapshot.doc(ordinals[position]);
                int vectorIndex = doc == Snapshot.ABSENT ? Snapshot.ABSENT : snapshot.vectorIndex(doc);
                int leaf = vectorIndex == Snapshot.ABSENT ? Snapshot.ABSENT : snapshot.leafIndex(doc);
                if (leaf == Snapshot.ABSENT || values[leaf] == null) {
                    leafOf[position] = Snapshot.ABSENT;
                    scores[position] = NO_SCORE;
                } else {
                    leafOf[position] = leaf;
                    vectorIndexOf[position] = vectorIndex;
                    present[leaf] = true;
                }
            }
            for (int leaf = 0; leaf < values.length; leaf++) {
                if (present[leaf]) {
                    scoreLeaf(leaf, count, scores);
                }
            }
        }

        private void scoreLeaf(int leaf, int count, float[] scores) throws IOException {
            int size = 0;
            for (int position = 0; position < count; position++) {
                if (leafOf[position] == leaf) {
                    batchNodes[size] = vectorIndexOf[position];
                    batchPositions[size++] = position;
                }
            }
            scorerOf(leaf).bulkScore(batchNodes, batchScores, size);
            for (int index = 0; index < size; index++) {
                scores[batchPositions[index]] = batchScores[index];
            }
        }

        private RandomVectorScorer scorerOf(int leaf) throws IOException {
            RandomVectorScorer scorer = scorers[leaf];
            if (scorer == null) {
                scorer = FlatVectorScorerUtil.getLucene99FlatVectorsScorer()
                        .getRandomVectorScorer(snapshot.similarity(), values[leaf], target);
                scorers[leaf] = scorer;
            }
            return scorer;
        }

        private void ensureCapacity(int count) {
            if (leafOf.length < count) {
                leafOf = new int[count];
                vectorIndexOf = new int[count];
                batchNodes = new int[count];
                batchPositions = new int[count];
                batchScores = new float[count];
            }
        }
    }
}
