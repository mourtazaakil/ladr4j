/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ForkJoinTask;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.jspecify.annotations.Nullable;

/**
 * Builds and updates the neighbor graph.
 *
 * <p>A new document's neighbors are its nearest documents according to Lucene's HNSW index. The new document is then
 * offered to each of those neighbors: it joins their list if it is closer than their farthest neighbor, or if their
 * list is not full. Lists are re-ranked on every offer, so neighbors whose document was deleted sink to the end and
 * are evicted first.
 */
public final class NeighborGraphUpdater {

    /** Documents per parallel task: large enough to amortize a task, small enough to balance the load. */
    private static final int CHUNK_SIZE = 256;

    private static final int[] NO_NEIGHBORS = new int[0];

    private NeighborGraphUpdater() {}

    /**
     * Inserts documents into the graph of a snapshot that already contains them.
     *
     * <p>The nearest neighbors of the new documents are searched in parallel, on the common fork-join pool; the graph is
     * then updated by the calling thread, which must be the only writer.
     *
     * @param snapshot a snapshot that contains the documents
     * @param firstOrdinal the ordinal of the first document to insert
     * @param count the number of consecutive ordinals to insert
     * @throws IOException if the index cannot be read
     */
    public static void insert(Snapshot snapshot, int firstOrdinal, int count) throws IOException {
        int[] @Nullable [] nearest = nearestInParallel(snapshot, firstOrdinal, count);
        VectorReader vectors = snapshot.vectorReader();
        NeighborGraph graph = snapshot.graph();
        for (int index = 0; index < count; index++) {
            int[] neighbors = nearest[index];
            if (neighbors == null) {
                continue; // Replaced or deleted within the same batch.
            }
            int ordinal = firstOrdinal + index;
            graph.setNeighbors(ordinal, neighbors);
            for (int neighbor : neighbors) {
                offer(vectors, graph, neighbor, ordinal);
            }
        }
    }

    /**
     * Recomputes the neighbor list of every document of a snapshot from its HNSW index, in parallel. Deleted documents
     * get an empty list and disappear from the lists of the others.
     *
     * @param snapshot the snapshot whose graph is rebuilt
     * @throws IOException if the index cannot be read
     */
    public static void rebuild(Snapshot snapshot) throws IOException {
        int count = snapshot.ordinalCount();
        int[] @Nullable [] nearest = nearestInParallel(snapshot, 0, count);
        NeighborGraph graph = snapshot.graph();
        for (int ordinal = 0; ordinal < count; ordinal++) {
            int[] neighbors = nearest[ordinal];
            graph.setNeighbors(ordinal, neighbors == null ? NO_NEIGHBORS : neighbors);
        }
    }

    // Returns the nearest neighbors of consecutive ordinals, or null for an ordinal without a live document. Each task
    // reads vectors through its own reader, as Lucene's vector values are not thread-safe; the searcher is. Every task
    // is joined before returning, even when one fails, so that none outlives the snapshot the caller then releases.
    private static int[] @Nullable [] nearestInParallel(Snapshot snapshot, int firstOrdinal, int count)
            throws IOException {
        int[] @Nullable [] nearest = new int[count][];
        int degree = snapshot.graph().degree();
        List<ForkJoinTask<?>> tasks = new ArrayList<>();
        for (int start = 0; start < count; start += CHUNK_SIZE) {
            int chunkStart = start;
            int chunkEnd = Math.min(count, start + CHUNK_SIZE);
            tasks.add(ForkJoinTask.adapt(() -> {
                VectorReader vectors = snapshot.vectorReader();
                for (int index = chunkStart; index < chunkEnd; index++) {
                    int ordinal = firstOrdinal + index;
                    float[] vector = vectors.copy(ordinal);
                    nearest[index] = vector == null ? null : nearest(snapshot, ordinal, vector, degree);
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
        return nearest;
    }

    // ForkJoinTask.adapt wraps a checked exception in a RuntimeException, and join() may wrap it again when the task
    // ran
    // on another thread: the IOException, if any, is somewhere in the cause chain.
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

    private static int[] nearest(Snapshot snapshot, int ordinal, float[] vector, int degree) throws IOException {
        int wanted = degree + 1; // The document finds itself.
        TopDocs top = snapshot.searcher().search(new KnnFloatVectorQuery(Fields.VECTOR, vector, wanted), wanted);
        int[] neighbors = new int[degree];
        int count = 0;
        for (ScoreDoc hit : top.scoreDocs) {
            int neighbor = snapshot.ordinal(hit.doc);
            if (neighbor != ordinal && neighbor != Snapshot.ABSENT && count < degree) {
                neighbors[count++] = neighbor;
            }
        }
        return Arrays.copyOf(neighbors, count);
    }

    private static void offer(VectorReader vectors, NeighborGraph graph, int node, int candidate) throws IOException {
        int[] current = graph.neighbors(node);
        for (int neighbor : current) {
            if (neighbor == candidate) {
                return;
            }
        }
        float[] nodeVector = vectors.copy(node);
        if (nodeVector == null) {
            return; // A deleted node is never scored nor expanded: its list is left as it is until the graph is
            // rebuilt.
        }
        int length = current.length + 1;
        int[] ordinals = Arrays.copyOf(current, length);
        ordinals[current.length] = candidate;
        float[] scores = new float[length];
        for (int index = 0; index < length; index++) {
            scores[index] = vectors.score(ordinals[index], nodeVector);
        }
        sortByDescendingScore(ordinals, scores);
        graph.setNeighbors(node, Arrays.copyOf(ordinals, Math.min(length, graph.degree())));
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
