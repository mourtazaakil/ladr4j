/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.Arrays;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.util.SparseFixedBitSet;
import org.jspecify.annotations.Nullable;

/**
 * One search through the neighbor graph for one target vector, at query and indexing time: the documents visited and
 * the best ones; each document is scored at most once, in bulk.
 *
 * <p>Not thread-safe: one instance per search, on the thread of its {@link VectorReader}.
 */
public final class GraphSearch {

    /** The number of documents scored in one bulk call; larger neighbor lists are scored in several calls. */
    private static final int BATCH_SIZE = 256;

    private final Snapshot snapshot;
    private final VectorReader.BulkScorer scorer;
    private final @Nullable FixedBitSet accepted;
    private final int ordinalBound;
    private final SparseFixedBitSet visited;
    private final TopScores best;
    private final int[] pending = new int[BATCH_SIZE];
    private final float[] pendingScores = new float[BATCH_SIZE];
    private int pendingCount;
    private int scored;

    private GraphSearch(
            Snapshot snapshot,
            VectorReader vectors,
            float[] target,
            @Nullable FixedBitSet accepted,
            int ordinalBound,
            int capacity) {
        this.snapshot = snapshot;
        this.scorer = vectors.bulkScorer(target);
        this.accepted = accepted;
        this.ordinalBound = ordinalBound;
        this.visited = new SparseFixedBitSet(Math.max(1, ordinalBound));
        this.best = new TopScores(capacity);
    }

    /**
     * Starts a search, with no document visited.
     *
     * @param snapshot the snapshot to search
     * @param vectors the vector reader of the calling thread
     * @param target the vector the documents are compared to, not modified during the search
     * @param accepted the Lucene document ids that may be visited, or {@code null} for all
     * @param ordinalBound the number of ordinals the search knows; higher ordinals are ignored
     * @param capacity the number of best documents kept, positive
     * @return the search
     */
    public static GraphSearch of(
            Snapshot snapshot,
            VectorReader vectors,
            float[] target,
            @Nullable FixedBitSet accepted,
            int ordinalBound,
            int capacity) {
        return new GraphSearch(snapshot, vectors, target, accepted, ordinalBound, capacity);
    }

    /**
     * Marks a document as visited without scoring it, so that the search never scores it: a document must not be its
     * own neighbor.
     *
     * @param ordinal the ordinal of the document
     */
    public void exclude(int ordinal) {
        if (ordinal >= 0 && ordinal < ordinalBound) {
            visited.set(ordinal);
        }
    }

    /**
     * Queues a document for bulk scoring unless it was visited, is unknown or is rejected by the filter.
     *
     * @param ordinal the ordinal of the document
     * @return whether the document was queued
     * @throws IOException if a vector cannot be read
     */
    public boolean visit(int ordinal) throws IOException {
        if (ordinal < 0 || ordinal >= ordinalBound || visited.getAndSet(ordinal) || !isAccepted(ordinal)) {
            return false;
        }
        pending[pendingCount++] = ordinal;
        if (pendingCount == BATCH_SIZE) {
            flush();
        }
        return true;
    }

    /**
     * Scores the queued documents in bulk and offers them, in the order they were queued, to the best documents. A
     * document without a live vector is dropped.
     *
     * @throws IOException if a vector cannot be read
     */
    public void flush() throws IOException {
        if (pendingCount == 0) {
            return;
        }
        scorer.score(pending, pendingCount, pendingScores);
        for (int index = 0; index < pendingCount; index++) {
            float score = pendingScores[index];
            if (score != VectorReader.NO_SCORE) {
                scored++;
                best.offer(pending[index], score);
            }
        }
        pendingCount = 0;
    }

    /**
     * Visits the first accepted live document of each of {@code count} equal ranges of {@code [0, bound)}.
     *
     * @param count the number of ranges
     * @param bound the number of ordinals spread over
     * @return the queued ordinals, in increasing order
     * @throws IOException if a vector cannot be read
     */
    public int[] visitSpread(int count, int bound) throws IOException {
        int ranges = Math.min(count, bound);
        int[] queued = new int[ranges];
        int found = 0;
        for (int range = 0; range < ranges; range++) {
            int end = (int) ((long) (range + 1) * bound / ranges);
            for (int ordinal = (int) ((long) range * bound / ranges); ordinal < end; ordinal++) {
                if (snapshot.doc(ordinal) != Snapshot.ABSENT && visit(ordinal)) {
                    queued[found++] = ordinal;
                    break;
                }
            }
        }
        flush();
        return Arrays.copyOf(queued, found);
    }

    /**
     * Visits the neighbors of a document, and scores them.
     *
     * @param ordinal the ordinal of the document
     * @throws IOException if a vector cannot be read
     */
    public void visitNeighbors(int ordinal) throws IOException {
        for (int neighbor : snapshot.graph().neighbors(ordinal)) {
            visit(neighbor);
        }
        flush();
    }

    /**
     * Expands the {@code width} best unexpanded documents per round until none is left or {@code maxIterations} rounds ran.
     *
     * @param width the number of best documents considered in each round
     * @param maxIterations the maximum number of rounds
     * @return the number of rounds performed
     * @throws IOException if a vector cannot be read
     */
    public int expand(int width, int maxIterations) throws IOException {
        var expanded = new SparseFixedBitSet(Math.max(1, ordinalBound));
        int iterations = 0;
        int[] frontier = unexpanded(best.top(width), expanded);
        while (frontier.length > 0 && iterations < maxIterations) {
            for (int ordinal : frontier) {
                visitNeighbors(ordinal);
            }
            iterations++;
            frontier = unexpanded(best.top(width), expanded);
        }
        return iterations;
    }

    // Returns the best documents that have not been expanded yet, and marks them expanded.
    private static int[] unexpanded(TopScores top, SparseFixedBitSet expanded) {
        int[] frontier = new int[top.size()];
        int count = 0;
        for (int index = 0; index < top.size(); index++) {
            int ordinal = top.idAt(index);
            if (!expanded.getAndSet(ordinal)) {
                frontier[count++] = ordinal;
            }
        }
        return Arrays.copyOf(frontier, count);
    }

    private boolean isAccepted(int ordinal) {
        if (accepted == null) {
            return true;
        }
        int doc = snapshot.doc(ordinal);
        return doc != Snapshot.ABSENT && accepted.get(doc);
    }

    /**
     * Returns the best documents found so far, as kept by a bounded heap that the caller may inspect or drain.
     *
     * @return the best documents, by ordinal
     */
    public TopScores best() {
        return best;
    }

    /**
     * Returns the number of documents scored so far.
     *
     * @return the number of documents whose vector was compared to the target
     */
    public int scored() {
        return scored;
    }
}
