/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SweepGridTest {

    @Test
    void valuesBelowTheLimitMergeIntoOnePointAtTheLimit() {
        assertThat(SweepGrid.effective(List.of(10, 50, 100, 200), 100)).containsExactly(100, 200);
    }

    @Test
    void valuesAboveTheLimitAreKept() {
        assertThat(SweepGrid.effective(SweepGrid.HNSW_CANDIDATE_COUNTS, 1))
                .containsExactlyElementsOf(SweepGrid.HNSW_CANDIDATE_COUNTS);
    }
}
