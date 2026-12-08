/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.index.VectorReader;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.Arrays;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.util.BitSetIterator;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.util.SparseFixedBitSet;
import org.jspecify.annotations.Nullable;

/**
 * The state of one LADR search: the documents visited so far and the best ones among them.
 *
 * <p>Each document is scored at most once. Memory is proportional to the number of documents visited, not to the size
 * of the corpus, except that a filter is first evaluated into a bit set with one bit per document. Not thread-safe: one
 * instance per search.
 */
final class GraphExploration {

    /** The number of documents scored in one bulk call; larger neighbor lists are scored in several calls. */
    private static final int BATCH_SIZE = 256;

    private final Snapshot snapshot;
    private final VectorReader.BulkScorer scorer;
    private final float[] queryVector;
    private final @Nullable Query filter;
    private final @Nullable FixedBitSet accepted;
    private final SparseFixedBitSet visited;
    private final TopScores best;
    private final int[] pending = new int[BATCH_SIZE];
    private final float[] pendingScores = new float[BATCH_SIZE];
    private int pendingCount;
    private int scored;
    private int comparedByHnsw;

    GraphExploration(Snapshot snapshot, float[] queryVector, @Nullable Query filter, int capacity) throws IOException {
        this.snapshot = snapshot;
        this.scorer = snapshot.vectorReader().bulkScorer(queryVector);
        this.queryVector = queryVector;
        this.filter = filter;
        this.accepted = Retrievals.accepted(snapshot, filter);
        this.visited = new SparseFixedBitSet(Math.max(1, snapshot.ordinalCount()));
        this.best = new TopScores(capacity);
    }

    /**
     * Visits the seed documents: the best BM25 matches, or, when the query shares no term with the corpus, the best
     * HNSW matches, so that a query is never left without a starting point.
     *
     * @return the ordinals of the seeds
     */
    int[] visitSeeds(@Nullable Query lexicalQuery, int count) throws IOException {
        TopDocs top = Retrievals.bm25(snapshot, lexicalQuery, filter, count);
        if (top.scoreDocs.length == 0) {
            top = Retrievals.hnsw(snapshot, queryVector, filter, count);
            comparedByHnsw = Math.toIntExact(top.totalHits.value());
        }
        int[] seeds = new int[top.scoreDocs.length];
        int found = 0;
        for (ScoreDoc hit : top.scoreDocs) {
            int ordinal = snapshot.ordinal(hit.doc);
            if (ordinal != Snapshot.ABSENT) {
                seeds[found++] = ordinal;
                visit(ordinal);
            }
        }
        flush();
        return Arrays.copyOf(seeds, found);
    }

    /**
     * Scores every document the filter accepts, if there are no more than {@code budget} of them. A selective filter
     * leaves the graph few paths between accepted documents, and scoring them all is then both exact and cheaper than
     * exploring.
     *
     * @param budget the number of documents a graph exploration would score at most
     * @return {@code true} if every accepted document was scored, {@code false} if there is no filter or it accepts more
     *     documents than {@code budget}, in which case nothing was scored
     */
    boolean visitAllAcceptedWithin(int budget) throws IOException {
        if (accepted == null || accepted.cardinality() > budget) {
            return false;
        }
        DocIdSetIterator docs = new BitSetIterator(accepted, accepted.cardinality());
        for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
            int ordinal = snapshot.ordinal(doc);
            if (ordinal != Snapshot.ABSENT) {
                visit(ordinal);
            }
        }
        flush();
        return true;
    }

    /** Visits the neighbors of a document. */
    void visitNeighbors(int ordinal) throws IOException {
        for (int neighbor : snapshot.graph().neighbors(ordinal)) {
            visit(neighbor);
        }
        flush();
    }

    /**
     * Queues a document for scoring, unless it was visited already, is unknown to the snapshot, or is rejected by the
     * filter. A rejected document is neither scored nor expanded: the exploration stays among accepted documents.
     */
    private void visit(int ordinal) throws IOException {
        if (ordinal >= snapshot.ordinalCount() || visited.getAndSet(ordinal) || !isAccepted(ordinal)) {
            return;
        }
        pending[pendingCount++] = ordinal;
        if (pendingCount == BATCH_SIZE) {
            flush();
        }
    }

    /** Scores the queued documents in bulk and offers them, in the order they were queued, to the best documents. */
    private void flush() throws IOException {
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

    private boolean isAccepted(int ordinal) {
        if (accepted == null) {
            return true;
        }
        int doc = snapshot.doc(ordinal);
        return doc != Snapshot.ABSENT && accepted.get(doc);
    }

    /** Returns the best documents found so far, as kept by a bounded heap that the caller may inspect. */
    TopScores best() {
        return best;
    }

    /**
     * Returns the number of documents whose vector was compared to the query vector: those scored by the exploration,
     * plus those the HNSW search compared when it had to find the seeds. A seed found by HNSW is counted by both.
     */
    int scored() {
        return scored + comparedByHnsw;
    }
}
