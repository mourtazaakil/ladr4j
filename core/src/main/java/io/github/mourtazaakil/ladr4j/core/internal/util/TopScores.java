/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.util;

/**
 * Keeps the identifiers with the highest scores among those offered, up to a fixed capacity.
 *
 * <p>A binary min-heap on primitive arrays: offering costs {@code O(log capacity)} and allocates nothing. Ties are
 * broken by identifier, lower first, so that results are reproducible. Not thread-safe.
 */
public final class TopScores {

    private final int[] ids;
    private final float[] scores;
    private int size;

    /**
     * Creates an empty instance.
     *
     * @param capacity the maximum number of identifiers kept, strictly positive
     */
    public TopScores(int capacity) {
        Arguments.requirePositive(capacity, "capacity");
        this.ids = new int[capacity];
        this.scores = new float[capacity];
    }

    /**
     * Offers an identifier. It is kept if there is room, or if it ranks above the lowest identifier kept, which it then
     * replaces.
     *
     * @param id the identifier
     * @param score its score, higher is better
     * @return {@code true} if the identifier is kept
     */
    public boolean offer(int id, float score) {
        if (size < ids.length) {
            ids[size] = id;
            scores[size] = score;
            siftUp(size++);
            return true;
        }
        if (!ranksBelow(ids[0], scores[0], id, score)) {
            return false;
        }
        ids[0] = id;
        scores[0] = score;
        siftDown(0);
        return true;
    }

    /**
     * Returns the number of identifiers kept.
     *
     * @return the size, at most the capacity
     */
    public int size() {
        return size;
    }

    /**
     * Returns an identifier kept, in no particular order.
     *
     * @param index an index between zero and {@link #size()}, exclusive
     * @return the identifier at that index
     */
    public int idAt(int index) {
        return ids[index];
    }

    /**
     * Returns the identifiers with the highest scores, in no particular order. This instance is unchanged.
     *
     * @param count the maximum number of identifiers returned, strictly positive
     * @return the {@code count} best identifiers, or all of them if fewer are kept
     */
    public TopScores top(int count) {
        TopScores top = new TopScores(count);
        for (int index = 0; index < size; index++) {
            top.offer(ids[index], scores[index]);
        }
        return top;
    }

    /**
     * Removes every identifier kept and returns them, highest score first, with their scores.
     *
     * @return the ranking; this instance is empty afterwards
     */
    public Ranking drain() {
        int count = size;
        int[] rankedIds = new int[count];
        float[] rankedScores = new float[count];
        for (int rank = count - 1; rank >= 0; rank--) {
            rankedIds[rank] = ids[0];
            rankedScores[rank] = scores[0];
            size--;
            if (size > 0) {
                ids[0] = ids[size];
                scores[0] = scores[size];
                siftDown(0);
            }
        }
        return new Ranking(rankedIds, rankedScores);
    }

    private static boolean ranksBelow(int id, float score, int otherId, float otherScore) {
        return score < otherScore || (score == otherScore && id > otherId);
    }

    private void siftUp(int index) {
        int child = index;
        while (child > 0) {
            int parent = (child - 1) >>> 1;
            if (!ranksBelow(ids[child], scores[child], ids[parent], scores[parent])) {
                return;
            }
            swap(child, parent);
            child = parent;
        }
    }

    private void siftDown(int index) {
        int parent = index;
        while (true) {
            int lowest = parent;
            int left = 2 * parent + 1;
            int right = left + 1;
            if (left < size && ranksBelow(ids[left], scores[left], ids[lowest], scores[lowest])) {
                lowest = left;
            }
            if (right < size && ranksBelow(ids[right], scores[right], ids[lowest], scores[lowest])) {
                lowest = right;
            }
            if (lowest == parent) {
                return;
            }
            swap(parent, lowest);
            parent = lowest;
        }
    }

    private void swap(int first, int second) {
        int id = ids[first];
        ids[first] = ids[second];
        ids[second] = id;
        float score = scores[first];
        scores[first] = scores[second];
        scores[second] = score;
    }

    /**
     * Identifiers in decreasing order of score, with their scores.
     *
     * @param ids the identifiers, best first
     * @param scores their scores, in the same order
     */
    @SuppressWarnings("ArrayRecordComponent") // Internal value, never compared or used as a key.
    public record Ranking(int[] ids, float[] scores) {}
}
