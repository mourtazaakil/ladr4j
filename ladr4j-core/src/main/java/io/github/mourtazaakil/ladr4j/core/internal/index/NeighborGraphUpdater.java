/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import java.io.IOException;
import java.util.Arrays;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;

/**
 * Inserts new documents into the neighbor graph.
 *
 * <p>A new document's neighbors are its nearest documents according to Lucene's HNSW index. The new document is then
 * offered to each of those neighbors: it joins their list if it is closer than their farthest neighbor, or if their
 * list is not full. Lists are re-ranked on every offer, so neighbors whose document was deleted sink to the end and
 * are evicted first.
 */
public final class NeighborGraphUpdater {

    private NeighborGraphUpdater() {}

    /**
     * Inserts documents into the graph of a snapshot that already contains them.
     *
     * @param snapshot a snapshot that contains the documents
     * @param firstOrdinal the ordinal of the first document to insert
     * @param count the number of consecutive ordinals to insert
     * @throws IOException if the index cannot be read
     */
    public static void insert(Snapshot snapshot, int firstOrdinal, int count) throws IOException {
        VectorReader vectors = snapshot.vectorReader();
        NeighborGraph graph = snapshot.graph();
        for (int ordinal = firstOrdinal; ordinal < firstOrdinal + count; ordinal++) {
            float[] vector = vectors.copy(ordinal);
            if (vector == null) {
                continue; // Replaced or deleted within the same batch.
            }
            int[] neighbors = nearest(snapshot, ordinal, vector, graph.degree());
            graph.setNeighbors(ordinal, neighbors);
            for (int neighbor : neighbors) {
                offer(vectors, graph, neighbor, ordinal);
            }
        }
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
            return; // A deleted node keeps its list as it is: it only serves as a path.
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
