/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ForkJoinTask;
import org.apache.lucene.analysis.Analyzer;
import org.jspecify.annotations.Nullable;

/**
 * Builds and updates the neighbor graph, by self-insertion: the graph links its own new documents, without Lucene's
 * HNSW index.
 *
 * <p>Documents are inserted in sub-batches of {@value #SUB_BATCH_SIZE}, so that a sub-batch sees the previous ones fully
 * linked and the memory needed does not depend on how many documents one call inserts. For each document of a
 * sub-batch, a {@link CandidateSearch} finds its neighbors in parallel: lexical seeds from the postings of its rarest
 * terms, an exploration of the graph from them, and an exact comparison with the rest of the sub-batch. The lists are
 * then set, and each new document is offered, by the writer thread, to each of its neighbors: it joins their list if
 * it is closer than their farthest neighbor, or if their list is not full. A similarity function is symmetric, so the score of an offer is already known;
 * only an accepted offer reads vectors, to re-rank the list. Lists are re-ranked on every accepted offer, so neighbors
 * whose document was deleted sink to the end and are evicted first.
 */
public final class NeighborGraphUpdater {

    /**
     * The number of documents inserted together. The exact comparison inside a sub-batch costs its square, so it is
     * kept small enough to stay a minor part of the work; and it is large enough to give every core many documents to
     * search in parallel.
     */
    private static final int SUB_BATCH_SIZE = 1024;

    /** Documents per parallel task: large enough to amortize a task, small enough to balance the load. */
    private static final int CHUNK_SIZE = 64;

    private static final int[] NO_NEIGHBORS = new int[0];

    private NeighborGraphUpdater() {}

    /**
     * Inserts documents into the graph of a snapshot that already contains them.
     *
     * <p>The neighbors of the new documents are searched in parallel, on the common fork-join pool; the graph is then
     * updated by the calling thread, which must be the only writer. A document that is no longer live, because a later
     * one replaced or deleted it, is given an empty list.
     *
     * @param snapshot a snapshot that contains the documents
     * @param analyzer the analyzer of the corpus, with which the text of a document is analyzed to find lexical seeds
     * @param firstOrdinal the ordinal of the first document to insert
     * @param count the number of consecutive ordinals to insert
     * @throws IOException if the index cannot be read
     */
    public static void insert(Snapshot snapshot, Analyzer analyzer, int firstOrdinal, int count) throws IOException {
        VectorReader vectors = snapshot.vectorReader();
        var frequencies = new DocFreqCache(snapshot.reader());
        int end = firstOrdinal + count;
        for (int start = firstOrdinal; start < end; start += SUB_BATCH_SIZE) {
            insertSubBatch(snapshot, analyzer, frequencies, vectors, start, Math.min(end, start + SUB_BATCH_SIZE));
        }
    }

    /**
     * Recomputes the neighbor list of every document of a snapshot: every live ordinal is inserted again, in ordinal
     * order, as if the graph were empty. Deleted documents get an empty list and disappear from the lists of the
     * others.
     *
     * <p>A list that is not rebuilt yet keeps its previous content, which concurrent readers may still use, and is
     * never read by the rebuild itself: a document only sees the documents inserted before it.
     *
     * @param snapshot the snapshot whose graph is rebuilt
     * @param analyzer the analyzer of the corpus
     * @throws IOException if the index cannot be read
     */
    public static void rebuild(Snapshot snapshot, Analyzer analyzer) throws IOException {
        insert(snapshot, analyzer, 0, snapshot.ordinalCount());
    }

    private static void insertSubBatch(
            Snapshot snapshot, Analyzer analyzer, DocFreqCache frequencies, VectorReader vectors, int start, int end)
            throws IOException {
        TopScores.@Nullable Ranking[] candidates = candidatesInParallel(snapshot, analyzer, frequencies, start, end);
        NeighborGraph graph = snapshot.graph();
        for (int index = 0; index < candidates.length; index++) {
            TopScores.Ranking ranking = candidates[index];
            int ordinal = start + index;
            if (ranking == null) {
                graph.setNeighbors(ordinal, NO_NEIGHBORS);
            } else {
                graph.setNeighbors(ordinal, ranking.ids());
                if (ranking.ids().length == graph.degree()) {
                    graph.setWorstScore(ordinal, ranking.scores()[ranking.scores().length - 1]);
                }
            }
        }
        // Every list of the sub-batch is set before any offer, which would otherwise be lost in a list set later.
        for (int index = 0; index < candidates.length; index++) {
            TopScores.Ranking ranking = candidates[index];
            if (ranking != null) {
                for (int rank = 0; rank < ranking.ids().length; rank++) {
                    offer(snapshot, vectors, ranking.ids()[rank], start + index, ranking.scores()[rank]);
                }
            }
        }
    }

    // Returns the neighbors of consecutive ordinals, or null for an ordinal without a live document. Each task opens
    // its own readers, as Lucene's vector values and stored fields are not thread-safe; the searcher is. Every task is
    // joined before returning, even when one fails, so that none outlives the snapshot the caller then releases.
    private static TopScores.@Nullable Ranking[] candidatesInParallel(
            Snapshot snapshot, Analyzer analyzer, DocFreqCache frequencies, int start, int end) throws IOException {
        TopScores.@Nullable Ranking[] candidates = new TopScores.Ranking[end - start];
        List<ForkJoinTask<?>> tasks = new ArrayList<>();
        for (int chunkStart = start; chunkStart < end; chunkStart += CHUNK_SIZE) {
            int first = chunkStart;
            int last = Math.min(end, chunkStart + CHUNK_SIZE);
            tasks.add(ForkJoinTask.adapt(() -> {
                var search = new CandidateSearch(snapshot, analyzer, frequencies, start, end);
                for (int ordinal = first; ordinal < last; ordinal++) {
                    candidates[ordinal - start] = search.neighbors(ordinal);
                }
                return null;
            }));
        }
        tasks.forEach(ForkJoinTask::fork);
        @Nullable Throwable failure = null;
        for (ForkJoinTask<?> task : tasks) {
            try {
                task.join();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw unwrap(failure);
        }
        return candidates;
    }

    // ForkJoinTask.adapt wraps a checked exception in a RuntimeException, and join() may wrap it again when the task
    // ran on another thread: the IOException, if any, is somewhere in the cause chain.
    private static IOException unwrap(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof IOException io) {
                return io;
            }
        }
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        return new IOException(failure);
    }

    /**
     * Offers a candidate to a node, which keeps it if it is closer than its farthest neighbor, or if its list is not
     * full. A full list whose worst score is known rejects a worse candidate without reading any vector.
     */
    private static void offer(Snapshot snapshot, VectorReader vectors, int node, int candidate, float score)
            throws IOException {
        NeighborGraph graph = snapshot.graph();
        int[] current = graph.neighbors(node);
        if (contains(current, candidate) || snapshot.doc(node) == Snapshot.ABSENT) {
            // A deleted node is never scored nor expanded: its list is left as it is until the graph is rebuilt.
            return;
        }
        float @Nullable [] currentScores = null;
        if (current.length == graph.degree()) {
            float worst = graph.worstScore(node);
            if (Float.isNaN(worst)) {
                currentScores = scoresAmong(vectors, node, current);
                if (currentScores == null) {
                    return;
                }
                worst = Float.POSITIVE_INFINITY;
                for (float currentScore : currentScores) {
                    worst = Math.min(worst, currentScore);
                }
                graph.setWorstScore(node, worst);
            }
            if (!(score > worst)) {
                return;
            }
        }
        if (currentScores == null) {
            currentScores = scoresAmong(vectors, node, current);
            if (currentScores == null) {
                return;
            }
        }
        int length = current.length + 1;
        int[] ordinals = Arrays.copyOf(current, length);
        ordinals[current.length] = candidate;
        float[] ranked = Arrays.copyOf(currentScores, length);
        ranked[current.length] = score;
        sortByDescendingScore(ordinals, ranked);
        int kept = Math.min(length, graph.degree());
        graph.setNeighbors(node, Arrays.copyOf(ordinals, kept));
        if (kept == graph.degree()) {
            graph.setWorstScore(node, ranked[kept - 1]);
        }
    }

    private static boolean contains(int[] ordinals, int ordinal) {
        for (int candidate : ordinals) {
            if (candidate == ordinal) {
                return true;
            }
        }
        return false;
    }

    // The similarity of a node to each of the given ordinals, or null if the node has no vector.
    private static float @Nullable [] scoresAmong(VectorReader vectors, int node, int[] ordinals) throws IOException {
        float[] nodeVector = vectors.copy(node);
        if (nodeVector == null) {
            return null;
        }
        float[] scores = new float[ordinals.length];
        vectors.bulkScorer(nodeVector).score(ordinals, ordinals.length, scores);
        return scores;
    }

    // Insertion sort: lists hold at most degree + 1 entries, and are almost sorted already.
    private static void sortByDescendingScore(int[] ordinals, float[] scores) {
        for (int index = 1; index < ordinals.length; index++) {
            int ordinal = ordinals[index];
            float score = scores[index];
            int position = index - 1;
            while (position >= 0 && scores[position] < score) {
                ordinals[position + 1] = ordinals[position];
                scores[position + 1] = scores[position];
                position--;
            }
            ordinals[position + 1] = ordinal;
            scores[position + 1] = score;
        }
    }
}
