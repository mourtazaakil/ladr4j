/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class NeighborGraphTest {

    private static final int DEGREE = 3;

    @Test
    void returnsTheNeighborsThatWereSet() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);

        graph.setNeighbors(2, new int[] {5, 1});

        assertThat(graph.neighbors(2)).containsExactly(5, 1);
        assertThat(graph.size()).isEqualTo(3);
        assertThat(graph.neighbors(0)).isEmpty();
    }

    @Test
    void copiesTheGivenNeighbors() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        int[] neighbors = {4, 7};

        graph.setNeighbors(0, neighbors);
        neighbors[0] = 9;

        assertThat(graph.neighbors(0)).containsExactly(4, 7);
    }

    @Test
    void growsBeyondItsInitialCapacity() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        int far = 100_000;

        graph.setNeighbors(far, new int[] {1});

        assertThat(graph.neighbors(far)).containsExactly(1);
        assertThat(graph.size()).isEqualTo(far + 1);
    }

    @Test
    void keepsNeighborsSetBeforeGrowing() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        graph.setNeighbors(1, new int[] {2});

        graph.grow(50_000);

        assertThat(graph.neighbors(1)).containsExactly(2);
        assertThat(graph.size()).isEqualTo(50_000);
    }

    @Test
    void treatsUnknownOrdinalsAsHavingNoNeighbors() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);

        assertThat(graph.neighbors(-1)).isEmpty();
        assertThat(graph.neighbors(Integer.MAX_VALUE)).isEmpty();
    }

    @Test
    void rejectsMoreNeighborsThanTheDegree() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);

        assertThatIllegalArgumentException().isThrownBy(() -> graph.setNeighbors(0, new int[] {1, 2, 3, 4}));
    }

    @Test
    void remembersTheWorstScoreOfAListUntilItIsReplaced() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        graph.setNeighbors(1, new int[] {2, 3, 4});
        assertThat(graph.worstScore(1)).isNaN();

        graph.setWorstScore(1, 0.25f);
        assertThat(graph.worstScore(1)).isEqualTo(0.25f);

        graph.setNeighbors(1, new int[] {2, 3, 5});
        assertThat(graph.worstScore(1)).isNaN();
    }

    @Test
    void keepsTheWorstScoresWhenGrowingAndForgetsThemOnRequest() {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        graph.setNeighbors(1, new int[] {2, 3, 4});
        graph.setWorstScore(1, 0.5f);

        graph.grow(50_000);
        assertThat(graph.worstScore(1)).isEqualTo(0.5f);
        assertThat(graph.worstScore(49_999)).isNaN();

        graph.forgetWorstScores();
        assertThat(graph.worstScore(1)).isNaN();
    }
}
