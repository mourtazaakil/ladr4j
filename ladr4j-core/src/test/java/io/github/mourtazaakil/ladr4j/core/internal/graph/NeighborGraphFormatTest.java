/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import org.apache.lucene.index.CorruptIndexException;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.IOContext;
import org.apache.lucene.store.IndexInput;
import org.apache.lucene.store.IndexOutput;
import org.junit.jupiter.api.Test;

class NeighborGraphFormatTest {

    private static final int DEGREE = 4;
    private static final String FILE_NAME = NeighborGraphFormat.fileName(7);

    @Test
    void readsBackWhatItWrote() throws IOException {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        graph.setNeighbors(0, new int[] {3, 1});
        graph.setNeighbors(3, new int[] {0, 1, 2, 4});
        graph.grow(6);

        try (Directory directory = new ByteBuffersDirectory()) {
            NeighborGraphFormat.write(graph, directory, FILE_NAME);
            NeighborGraph read = NeighborGraphFormat.read(directory, FILE_NAME);

            assertThat(read.degree()).isEqualTo(DEGREE);
            assertThat(read.size()).isEqualTo(6);
            for (int ordinal = 0; ordinal < graph.size(); ordinal++) {
                assertThat(read.neighbors(ordinal)).containsExactly(graph.neighbors(ordinal));
            }
        }
    }

    @Test
    void detectsACorruptedFile() throws IOException {
        NeighborGraph graph = NeighborGraph.create(DEGREE);
        graph.setNeighbors(0, new int[] {1, 2, 3});

        try (Directory directory = new ByteBuffersDirectory()) {
            NeighborGraphFormat.write(graph, directory, FILE_NAME);
            String corrupted = "corrupted-" + FILE_NAME;
            copyWithFlippedByte(directory, FILE_NAME, corrupted);

            assertThatExceptionOfType(CorruptIndexException.class)
                    .isThrownBy(() -> NeighborGraphFormat.read(directory, corrupted));
        }
    }

    @Test
    void namesFilesByGeneration() {
        assertThat(NeighborGraphFormat.isGraphFile(NeighborGraphFormat.fileName(0)))
                .isTrue();
        assertThat(NeighborGraphFormat.fileName(1)).isNotEqualTo(NeighborGraphFormat.fileName(2));
        assertThat(NeighborGraphFormat.isGraphFile("segments_1")).isFalse();
    }

    private static void copyWithFlippedByte(Directory directory, String source, String target) throws IOException {
        byte[] bytes;
        try (IndexInput input = directory.openInput(source, IOContext.DEFAULT)) {
            bytes = new byte[Math.toIntExact(input.length())];
            input.readBytes(bytes, 0, bytes.length);
        }
        bytes[bytes.length / 2] ^= 0x7F;
        try (IndexOutput output = directory.createOutput(target, IOContext.DEFAULT)) {
            output.writeBytes(bytes, bytes.length);
        }
    }
}
