/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.mourtazaakil.ladr4j.core.Corpus.VectorIndex;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;

class CommitDataTest {

    private static final int DIMENSION = 8;
    private static final int DEGREE = 4;
    private static final String VECTOR_INDEXES_KEY = "ladr4j.vector.indexes";

    private static CommitData initial(Set<VectorIndex> indexes) {
        return CommitData.initial(DIMENSION, VectorSimilarityFunction.COSINE, DEGREE, indexes);
    }

    @Test
    void roundTripsEveryCombinationOfVectorIndexes() {
        for (Set<VectorIndex> indexes : Set.of(
                EnumSet.of(VectorIndex.NEIGHBOR_GRAPH),
                EnumSet.of(VectorIndex.HNSW),
                EnumSet.of(VectorIndex.NEIGHBOR_GRAPH, VectorIndex.HNSW))) {
            CommitData written = initial(indexes).withProgress(3, 17);

            assertThat(CommitData.fromUserData(written.toUserData())).isEqualTo(written);
        }
    }

    @Test
    void readsACommitWrittenBeforeVectorIndexesWereRecordedAsHoldingBoth() {
        Map<String, String> legacy =
                new HashMap<>(initial(Set.of(VectorIndex.HNSW)).toUserData());
        legacy.remove(VECTOR_INDEXES_KEY);

        assertThat(CommitData.fromUserData(legacy).vectorIndexes())
                .containsExactlyInAnyOrder(VectorIndex.NEIGHBOR_GRAPH, VectorIndex.HNSW);
    }

    @Test
    void refusesVectorIndexesThisReleaseDoesNotKnow() {
        Map<String, String> userData =
                new HashMap<>(initial(Set.of(VectorIndex.HNSW)).toUserData());
        userData.put(VECTOR_INDEXES_KEY, "HNSW,QUANTIZED");

        assertThatIllegalStateException()
                .isThrownBy(() -> CommitData.fromUserData(userData))
                .withMessageContaining("HNSW,QUANTIZED");
    }

    @Test
    void refusesToHoldNoVectorIndex() {
        assertThatIllegalArgumentException().isThrownBy(() -> initial(Set.of()));
    }
}
