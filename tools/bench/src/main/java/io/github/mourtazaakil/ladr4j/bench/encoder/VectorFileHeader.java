/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.lucene.index.VectorSimilarityFunction;

/** What a vector file declares about its vectors, and where its entries start; see {@link CachedEncoder}. */
record VectorFileHeader(int dimension, VectorSimilarityFunction similarity, long dataStart) {

    private static final int MAGIC = 0x4C415643;
    private static final int FORMAT_VERSION = 1;
    private static final int FIXED_HEADER_BYTES = 4 * Integer.BYTES;
    private static final int MAX_NAME_BYTES = 1 << 16;
    private static final int MAX_DIMENSION = 1 << 16;
    private static final String NOT_A_CACHE = "not a vector cache, or its header is damaged: ";

    static byte[] encode(Encoder encoder, String encoderId) {
        byte[] similarity = encoder.similarity().name().getBytes(StandardCharsets.UTF_8);
        byte[] id = encoderId.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(FIXED_HEADER_BYTES + similarity.length + Integer.BYTES + id.length)
                .putInt(MAGIC)
                .putInt(FORMAT_VERSION)
                .putInt(encoder.dimension())
                .putInt(similarity.length)
                .put(similarity)
                .putInt(id.length)
                .put(id)
                .array();
    }

    // Reads the header of an existing file and checks it was written for the encoder identifier.
    static VectorFileHeader read(FileChannel channel, Path file, String encoderId) throws IOException {
        long size = channel.size();
        ByteBuffer fixed = ByteBuffer.allocate(FIXED_HEADER_BYTES);
        if (size < FIXED_HEADER_BYTES) {
            throw notACache(file);
        }
        VectorFile.readFully(channel, fixed, 0);
        fixed.flip();
        if (fixed.getInt() != MAGIC) {
            throw notACache(file);
        }
        int version = fixed.getInt();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException(
                    "the vector cache " + file + " has format version " + version + ", expected " + FORMAT_VERSION);
        }
        int dimension = fixed.getInt();
        if (dimension <= 0 || dimension > MAX_DIMENSION) {
            throw new IllegalArgumentException(NOT_A_CACHE + file + " (dimension " + dimension + ")");
        }
        int similarityLength = fixed.getInt();
        String similarityName = readName(channel, file, FIXED_HEADER_BYTES, similarityLength, size);
        long position = FIXED_HEADER_BYTES + (long) similarityLength;
        ByteBuffer idLength = ByteBuffer.allocate(Integer.BYTES);
        if (position + Integer.BYTES > size) {
            throw notACache(file);
        }
        VectorFile.readFully(channel, idLength, position);
        position += Integer.BYTES;
        int idBytes = idLength.flip().getInt();
        String id = readName(channel, file, position, idBytes, size);
        position += idBytes;
        if (!id.equals(encoderId)) {
            throw new IllegalArgumentException(
                    "the vector cache " + file + " was written by the encoder '" + id + "', not '" + encoderId + "'");
        }
        try {
            return new VectorFileHeader(dimension, VectorSimilarityFunction.valueOf(similarityName), position);
        } catch (IllegalArgumentException e) {
            throw notACache(file);
        }
    }

    // Fails if the encoder does not produce the vectors the file holds.
    void requireMatch(Path file, Encoder encoder) {
        if (dimension != encoder.dimension()) {
            throw new IllegalArgumentException("the vector cache " + file + " has dimension " + dimension
                    + ", the encoder " + encoder.dimension());
        }
        if (similarity != encoder.similarity()) {
            throw new IllegalArgumentException("the vector cache " + file + " was written for the similarity "
                    + similarity + ", but the encoder uses " + encoder.similarity());
        }
    }

    private static String readName(FileChannel channel, Path file, long position, int length, long size)
            throws IOException {
        if (length < 0 || length > MAX_NAME_BYTES || position + length > size) {
            throw notACache(file);
        }
        ByteBuffer bytes = ByteBuffer.allocate(length);
        VectorFile.readFully(channel, bytes, position);
        return new String(bytes.array(), StandardCharsets.UTF_8);
    }

    private static IllegalArgumentException notACache(Path file) {
        return new IllegalArgumentException(NOT_A_CACHE + file);
    }
}
