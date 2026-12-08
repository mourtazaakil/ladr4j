/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.index.GraphSearch;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.Arrays;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.util.BitSetIterator;
import org.apache.lucene.util.FixedBitSet;
import org.jspecify.annotations.Nullable;

/**
 * The state of one LADR search: the seeds of a query and the graph exploration that starts from them.
 *
 * <p>This class finds the seeds, which needs the lexical query, the filter and the HNSW index; the exploration itself
 * is a {@link GraphSearch}. Each document is scored at most once. Memory is proportional to the number of documents
 * visited, not to the size of the corpus, except that a filter is first evaluated into a bit set with one bit per
 * document. Not thread-safe: one instance per search.
 */
final class GraphExploration {

    private final Snapshot snapshot;
    private final float[] queryVector;
    private final @Nullable Query filter;
    private final @Nullable FixedBitSet accepted;
    private final GraphSearch search;
    private int comparedByHnsw;

    GraphExploration(Snapshot snapshot, float[] queryVector, @Nullable Query filter, int capacity) throws IOException {
        this.snapshot = snapshot;
        this.queryVector = queryVector;
        this.filter = filter;
        this.accepted = Retrievals.accepted(snapshot, filter);
        this.search = GraphSearch.of(
                snapshot, snapshot.vectorReader(), queryVector, accepted, snapshot.ordinalCount(), capacity);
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
                search.visit(ordinal);
            }
        }
        search.flush();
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
                search.visit(ordinal);
            }
        }
        search.flush();
        return true;
    }

    /** Visits the neighbors of a document. */
    void visitNeighbors(int ordinal) throws IOException {
        search.visitNeighbors(ordinal);
    }

    /**
     * Expands the best documents found so far, round after round, until the {@code width} best have all been expanded
     * or {@code maxIterations} rounds were performed; returns the number of rounds.
     */
    int expand(int width, int maxIterations) throws IOException {
        return search.expand(width, maxIterations);
    }

    /** Returns the best documents found so far, as kept by a bounded heap that the caller may inspect. */
    TopScores best() {
        return search.best();
    }

    /**
     * Returns the number of documents whose vector was compared to the query vector: those scored by the exploration,
     * plus those the HNSW search compared when it had to find the seeds. A seed found by HNSW is counted by both.
     */
    int scored() {
        return search.scored() + comparedByHnsw;
    }
}
