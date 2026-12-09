/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class BenchRetrieversTest {

    @Test
    void valuesBelowTheLimitMergeIntoOnePointAtTheLimit() {
        assertThat(BenchRetrievers.effective(List.of(10, 50, 100, 200), 100)).containsExactly(100, 200);
    }

    @Test
    void valuesAboveTheLimitAreKept() {
        assertThat(BenchRetrievers.effective(BenchRetrievers.HNSW_CANDIDATE_COUNTS, 1))
                .containsExactlyElementsOf(BenchRetrievers.HNSW_CANDIDATE_COUNTS);
    }
}
