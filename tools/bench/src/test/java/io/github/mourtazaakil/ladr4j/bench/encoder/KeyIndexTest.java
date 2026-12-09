/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KeyIndexTest {

    private static final int KEYS = 5_000;

    @Test
    void findsEveryKeyAfterGrowingBeyondItsInitialCapacity() {
        var index = new KeyIndex();
        for (int i = 0; i < KEYS; i++) {
            index.add(i, i * 31L);
        }

        assertThat(index.size()).isEqualTo(KEYS);
        for (int i = 0; i < KEYS; i++) {
            assertThat(index.get(i, i * 31L)).isEqualTo(i);
        }
        assertThat(index.get(-1, 0)).isEqualTo(-1);
    }

    @Test
    void theFirstEntryOfAKeyWinsAndALaterOneStillTakesANumber() {
        var index = new KeyIndex();
        index.add(1, 2);
        index.add(1, 2);

        assertThat(index.get(1, 2)).isZero();
        assertThat(index.size()).isEqualTo(2);
    }
}
