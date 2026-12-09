/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * The file behind a {@link CachedEncoder}: a header, then fixed-size entries, with the keys indexed in memory.
 *
 * <p>Lookups and reads are concurrent; {@link #append} has a single writer, which the caller guarantees.
 */
final class VectorFile implements Closeable {

    private static final int KEY_BYTES = 2 * Long.BYTES;
    private static final int CHUNK_BYTES = 1 << 20;

    private final FileChannel channel;
    private final Path path;
    private final VectorFileHeader header;
    private final int vectorBytes;
    private final KeyIndex index = new KeyIndex();
    private final ReentrantReadWriteLock indexLock = new ReentrantReadWriteLock();

    private VectorFile(FileChannel channel, Path path, VectorFileHeader header) {
        this.channel = channel;
        this.path = path;
        this.header = header;
        this.vectorBytes = Math.multiplyExact(header.dimension(), Float.BYTES);
    }

    /** Writes the header of a new file for the vectors of an encoder. */
    static VectorFile create(FileChannel channel, Path path, Encoder encoder, String encoderId) throws IOException {
        byte[] bytes = VectorFileHeader.encode(encoder, encoderId);
        writeFully(channel, ByteBuffer.wrap(bytes), 0);
        var header = new VectorFileHeader(encoder.dimension(), encoder.similarity(), bytes.length);
        return new VectorFile(channel, path, header).scanEntries();
    }

    /** Reads the header of an existing file and checks that it was written for the encoder identifier. */
    static VectorFile open(FileChannel channel, Path path, String encoderId) throws IOException {
        return new VectorFile(channel, path, VectorFileHeader.read(channel, path, encoderId)).scanEntries();
    }

    int dimension() {
        return header.dimension();
    }

    VectorSimilarityFunction similarity() {
        return header.similarity();
    }

    /** Fails if the encoder does not produce the vectors that the file holds. */
    void requireMatch(Encoder encoder) {
        header.requireMatch(path, encoder);
    }

    /** Returns the number of the entry of a key, or -1. */
    int find(CacheKey key) {
        indexLock.readLock().lock();
        try {
            return index.get(key.high(), key.low());
        } finally {
            indexLock.readLock().unlock();
        }
    }

    float[] read(int entry) {
        ByteBuffer buffer = ByteBuffer.allocate(vectorBytes).order(ByteOrder.LITTLE_ENDIAN);
        long position = header.dataStart() + (long) entry * (KEY_BYTES + vectorBytes) + KEY_BYTES;
        try {
            readFully(channel, buffer, position);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read from the vector cache", e);
        }
        float[] vector = new float[dimension()];
        buffer.flip().asFloatBuffer().get(vector);
        return vector;
    }

    /** Appends entries after the last one, writing at most {@link #CHUNK_BYTES} at a time. */
    void append(Map<CacheKey, float[]> entries) {
        int entryBytes = KEY_BYTES + vectorBytes;
        int entriesPerChunk = Math.max(1, CHUNK_BYTES / entryBytes);
        ByteBuffer buffer = ByteBuffer.allocate(Math.min(entries.size(), entriesPerChunk) * entryBytes)
                .order(ByteOrder.LITTLE_ENDIAN);
        try {
            long position = header.dataStart() + (long) index.size() * entryBytes;
            for (var entry : entries.entrySet()) {
                buffer.putLong(entry.getKey().high()).putLong(entry.getKey().low());
                buffer.asFloatBuffer().put(entry.getValue());
                buffer.position(buffer.position() + vectorBytes);
                if (!buffer.hasRemaining()) {
                    position = flush(buffer, position);
                }
            }
            if (buffer.position() > 0) {
                flush(buffer, position);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot append to the vector cache", e);
        }
        indexLock.writeLock().lock();
        try {
            entries.keySet().forEach(key -> index.add(key.high(), key.low()));
        } finally {
            indexLock.writeLock().unlock();
        }
    }

    // Writes the filled part of the buffer at a position, empties it and returns the position that follows.
    private long flush(ByteBuffer buffer, long position) throws IOException {
        buffer.flip();
        long next = position + buffer.remaining();
        writeFully(channel, buffer, position);
        buffer.clear();
        return next;
    }

    /** Forces the entries to disk and closes the file. */
    @Override
    public void close() throws IOException {
        try (channel) {
            channel.force(true);
        }
    }

    // Builds the index of the keys and drops a partial last entry.
    private VectorFile scanEntries() throws IOException {
        long dataStart = header.dataStart();
        int entryBytes = KEY_BYTES + vectorBytes;
        long entries = (channel.size() - dataStart) / entryBytes;
        long end = dataStart + entries * entryBytes;
        if (end != channel.size()) {
            channel.truncate(end);
        }
        int entriesPerChunk = Math.max(1, CHUNK_BYTES / entryBytes);
        ByteBuffer chunk = ByteBuffer.allocate(entriesPerChunk * entryBytes).order(ByteOrder.LITTLE_ENDIAN);
        long scanned = 0;
        while (scanned < entries) {
            int count = (int) Math.min(entriesPerChunk, entries - scanned);
            chunk.clear().limit(count * entryBytes);
            readFully(channel, chunk, dataStart + scanned * entryBytes);
            for (int i = 0; i < count; i++) {
                index.add(chunk.getLong(i * entryBytes), chunk.getLong(i * entryBytes + Long.BYTES));
            }
            scanned += count;
        }
        return this;
    }

    static void readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long next = position;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, next);
            if (read < 0) {
                throw new IOException("unexpected end of the vector cache at offset " + next);
            }
            next += read;
        }
    }

    private static void writeFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long next = position;
        while (buffer.hasRemaining()) {
            next += channel.write(buffer, next);
        }
    }
}
