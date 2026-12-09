/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

/** Open-addressing map from a 128-bit key to the position of its entry in the file; the first key wins. */
final class KeyIndex {

    private static final int INITIAL_CAPACITY = 1 << 10;
    private static final int MAX_LOAD_DENOMINATOR = 2;

    private long[] highs = new long[INITIAL_CAPACITY];
    private long[] lows = new long[INITIAL_CAPACITY];
    private int[] entries = new int[INITIAL_CAPACITY]; // entry number + 1; 0 is an empty slot
    private int count;

    int size() {
        return count;
    }

    // Returns the number of the entry, or -1.
    int get(long high, long low) {
        int mask = entries.length - 1;
        for (int slot = (int) low & mask; entries[slot] != 0; slot = (slot + 1) & mask) {
            if (highs[slot] == high && lows[slot] == low) {
                return entries[slot] - 1;
            }
        }
        return -1;
    }

    // Registers the next entry of the file, which has the next number even if its key is already known.
    void add(long high, long low) {
        int number = count++;
        if (count * MAX_LOAD_DENOMINATOR > entries.length) {
            grow();
        }
        int mask = entries.length - 1;
        int slot = (int) low & mask;
        while (entries[slot] != 0) {
            if (highs[slot] == high && lows[slot] == low) {
                return;
            }
            slot = (slot + 1) & mask;
        }
        highs[slot] = high;
        lows[slot] = low;
        entries[slot] = number + 1;
    }

    private void grow() {
        long[] oldHighs = highs;
        long[] oldLows = lows;
        int[] oldEntries = entries;
        int capacity = oldEntries.length * 2;
        highs = new long[capacity];
        lows = new long[capacity];
        entries = new int[capacity];
        int mask = capacity - 1;
        for (int i = 0; i < oldEntries.length; i++) {
            if (oldEntries[i] != 0) {
                int slot = (int) oldLows[i] & mask;
                while (entries[slot] != 0) {
                    slot = (slot + 1) & mask;
                }
                highs[slot] = oldHighs[i];
                lows[slot] = oldLows[i];
                entries[slot] = oldEntries[i];
            }
        }
    }
}
