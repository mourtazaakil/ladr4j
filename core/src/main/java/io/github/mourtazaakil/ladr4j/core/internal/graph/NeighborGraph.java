/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.graph;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * For every document ordinal, the ordinals of its nearest neighbors, closest first.
 *
 * <p>Each node has at most {@link #degree()} neighbors. A neighbor list is immutable once published: an update replaces
 * the whole list, with release semantics, and readers load it with acquire semantics. A concurrent reader therefore
 * sees either the previous list or the new one, never a partially written one.
 *
 * <p>One thread writes, any number of threads read. Readers may see ordinals that were added after they started; they
 * are expected to ignore ordinals they do not know.
 *
 * <p>For the writer's benefit, the graph also remembers, per node, the score of the last neighbor of a full list
 * ({@linkplain #worstScore the worst score}), so that a candidate worse than every neighbor of a full list can be
 * rejected without reading any vector. This memory is for the writer thread only and is never persisted: it costs four
 * bytes per node, and is unknown after loading a graph.
 */
public final class NeighborGraph {

    private static final int[] NO_NEIGHBORS = new int[0];
    private static final int INITIAL_CAPACITY = 1024;

    /** The worst score of a node whose list changed since it was last computed: not a number, so never ordered. */
    private static final float UNKNOWN_SCORE = Float.NaN;

    private static final VarHandle ROWS = MethodHandles.arrayElementVarHandle(int[][].class);

    private final int degree;
    private volatile int[][] rows;
    private volatile int size;
    // Written and read by the writer thread only.
    private float[] worstScores;

    private NeighborGraph(int degree, int[][] rows, int size) {
        this.degree = degree;
        this.rows = rows;
        this.size = size;
        this.worstScores = unknownScores(rows.length);
    }

    /**
     * Creates an empty graph.
     *
     * @param degree the maximum number of neighbors per node, strictly positive
     * @return the graph
     */
    public static NeighborGraph create(int degree) {
        Arguments.requirePositive(degree, "degree");
        return new NeighborGraph(degree, new int[INITIAL_CAPACITY][], 0);
    }

    /**
     * Returns the maximum number of neighbors per node.
     *
     * @return the degree
     */
    public int degree() {
        return degree;
    }

    /**
     * Returns the number of nodes: one more than the highest ordinal that was given neighbors or that {@link #grow} made room for.
     *
     * @return the number of nodes
     */
    public int size() {
        return size;
    }

    /**
     * Returns the neighbors of a node, closest first.
     *
     * <p>The returned array is shared and must not be modified.
     *
     * @param ordinal the ordinal of the node
     * @return its neighbors, empty if the node is unknown or has none
     */
    public int[] neighbors(int ordinal) {
        int[][] current = rows;
        if (ordinal < 0 || ordinal >= current.length) {
            return NO_NEIGHBORS;
        }
        int[] row = (int[]) ROWS.getAcquire(current, ordinal);
        return row == null ? NO_NEIGHBORS : row;
    }

    /**
     * Replaces the neighbors of a node. Called by the single writer only. The worst score of the node becomes unknown;
     * the writer may record it afterwards with {@link #setWorstScore}.
     *
     * @param ordinal the ordinal of the node, zero or positive
     * @param neighbors its neighbors, closest first, at most {@link #degree()}; the array is copied
     * @throws IllegalArgumentException if the ordinal is negative or there are too many neighbors
     */
    public void setNeighbors(int ordinal, int[] neighbors) {
        if (ordinal < 0) {
            throw new IllegalArgumentException("ordinal must not be negative, but was " + ordinal);
        }
        if (neighbors.length > degree) {
            throw new IllegalArgumentException(
                    "a node has at most " + degree + " neighbors, but " + neighbors.length + " were given");
        }
        int[][] current = ensureCapacity(ordinal + 1);
        worstScores[ordinal] = UNKNOWN_SCORE;
        ROWS.setRelease(current, ordinal, neighbors.length == 0 ? NO_NEIGHBORS : neighbors.clone());
        if (ordinal >= size) {
            size = ordinal + 1;
        }
    }

    /**
     * Returns the score of the last neighbor of a full list, as last recorded by the writer: the similarity between the
     * node and its farthest neighbor. Called by the single writer only.
     *
     * @param ordinal the ordinal of the node
     * @return the score, or {@link Float#NaN} if it is unknown: after the list was replaced, after the graph was loaded,
     *     or if the list is not full
     */
    public float worstScore(int ordinal) {
        return ordinal >= 0 && ordinal < worstScores.length ? worstScores[ordinal] : UNKNOWN_SCORE;
    }

    /**
     * Records the score of the last neighbor of the current list of a node. Called by the single writer only, after
     * {@link #setNeighbors} and as long as the list is unchanged.
     *
     * @param ordinal the ordinal of the node, which must have been given neighbors
     * @param score the similarity between the node and its last neighbor
     */
    public void setWorstScore(int ordinal, float score) {
        worstScores[ordinal] = score;
    }

    /**
     * Declares that ordinals below {@code newSize} exist, even if some have no neighbors yet.
     *
     * @param newSize the new number of nodes; ignored if not larger than the current one
     */
    public void grow(int newSize) {
        if (newSize > size) {
            ensureCapacity(newSize);
            size = newSize;
        }
    }

    /**
     * Makes the worst score of every node unknown. The writer calls it when documents were deleted, since a recorded
     * score may belong to a neighbor that no longer exists, and a list that holds one must accept any candidate.
     */
    public void forgetWorstScores() {
        Arrays.fill(worstScores, UNKNOWN_SCORE);
    }

    private int[][] ensureCapacity(int capacity) {
        int[][] current = rows;
        if (capacity <= current.length) {
            return current;
        }
        int newLength = Math.max(capacity, current.length + (current.length >> 1));
        int[][] grown = new int[newLength][];
        for (int ordinal = 0; ordinal < current.length; ordinal++) {
            grown[ordinal] = (int[]) ROWS.getAcquire(current, ordinal);
        }
        float[] grownScores = unknownScores(newLength);
        System.arraycopy(worstScores, 0, grownScores, 0, worstScores.length);
        rows = grown;
        worstScores = grownScores;
        return grown;
    }

    private static float[] unknownScores(int length) {
        float[] scores = new float[length];
        Arrays.fill(scores, UNKNOWN_SCORE);
        return scores;
    }

    @Override
    public String toString() {
        return "NeighborGraph[degree=" + degree + ", size=" + size + "]";
    }
}
