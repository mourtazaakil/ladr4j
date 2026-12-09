/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.retrieval;

import io.github.mourtazaakil.ladr4j.core.internal.index.GraphSearch;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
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
public final class GraphExploration {

    private final Snapshot snapshot;
    private final float[] queryVector;
    private final @Nullable Query filter;
    private final @Nullable FixedBitSet accepted;
    private final GraphSearch search;
    private final boolean hnsw;
    private int comparedByHnsw;

    /**
     * Starts the exploration of a query.
     *
     * @param snapshot the snapshot to explore
     * @param queryVector the query vector
     * @param filter the filter, or {@code null} to accept every document
     * @param capacity the number of best documents to keep
     * @param hnsw whether the corpus has an HNSW index, which finds seeds when the lexical query finds none
     * @throws IOException if the index cannot be read
     */
    public GraphExploration(Snapshot snapshot, float[] queryVector, @Nullable Query filter, int capacity, boolean hnsw)
            throws IOException {
        this.snapshot = snapshot;
        this.hnsw = hnsw;
        this.queryVector = queryVector;
        this.filter = filter;
        this.accepted = Retrievals.accepted(snapshot, filter);
        this.search = GraphSearch.of(
                snapshot, snapshot.vectorReader(), queryVector, accepted, snapshot.ordinalCount(), capacity);
    }

    /**
     * Visits the seed documents: the best BM25 matches of the rarest terms of the query (see {@link SeedQueries}), or
     * of the whole query when that finds none, or, when the query shares no term with the corpus, a fallback
     * that gives a query a starting point nevertheless: the best HNSW matches if the corpus has an HNSW index, otherwise
     * a deterministic spread of {@code count} documents over the ordinals, as indexing does to link a document that has
     * no lexical seed. The spread does not depend on the query: it is the starting point that a choice of entry points,
     * made from the vectors, is meant to improve.
     *
     * @param lexicalQuery the BM25 query of the request, or {@code null}
     * @param count the number of seeds wanted
     * @return the ordinals of the seeds
     * @throws IOException if the index cannot be read
     */
    public int[] visitSeeds(@Nullable Query lexicalQuery, int count) throws IOException {
        Query seedQuery = SeedQueries.rareTerms(snapshot.reader(), lexicalQuery);
        TopDocs top = Retrievals.bm25(snapshot, seedQuery, filter, count);
        if (top.scoreDocs.length == 0 && !Objects.equals(seedQuery, lexicalQuery)) {
            top = Retrievals.bm25(snapshot, lexicalQuery, filter, count);
        }
        if (top.scoreDocs.length == 0) {
            if (!hnsw) {
                return search.visitSpread(count, snapshot.ordinalCount());
            }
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
     * @throws IOException if the index cannot be read
     */
    public boolean visitAllAcceptedWithin(int budget) throws IOException {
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

    /**
     * Visits the neighbors of a document.
     *
     * @param ordinal the ordinal of the document
     * @throws IOException if the index cannot be read
     */
    public void visitNeighbors(int ordinal) throws IOException {
        search.visitNeighbors(ordinal);
    }

    /**
     * Expands the best documents found so far, round after round, until the {@code width} best have all been expanded
     * or {@code maxIterations} rounds were performed.
     *
     * @param width the number of best documents to expand
     * @param maxIterations the maximum number of rounds
     * @return the number of rounds performed
     * @throws IOException if the index cannot be read
     */
    public int expand(int width, int maxIterations) throws IOException {
        return search.expand(width, maxIterations);
    }

    /**
     * Returns the best documents found so far, as kept by a bounded heap that the caller may inspect.
     *
     * @return the heap
     */
    public TopScores best() {
        return search.best();
    }

    /**
     * Returns the number of documents whose vector was compared to the query vector: those scored by the exploration,
     * plus those the HNSW search compared when it had to find the seeds. A seed found by HNSW is counted by both.
     *
     * @return the number of comparisons
     */
    public int scored() {
        return search.scored() + comparedByHnsw;
    }
}
