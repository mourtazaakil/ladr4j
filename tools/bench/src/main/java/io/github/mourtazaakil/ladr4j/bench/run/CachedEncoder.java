/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.run;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.jspecify.annotations.Nullable;

/**
 * Persists the vectors of another encoder in a file, so that a text is encoded once for all the runs that use the file.
 *
 * <p>Encoding dominates the cost of indexing a dataset on a CPU, and it is the same whatever the index that stores the
 * vectors. With this cache, re-indexing a dataset, or a subset of it, costs only the work of the index. A benchmark
 * that encodes every query before measuring also keeps the encoding out of the latencies.
 *
 * <h2>File format</h2>
 *
 * <p>All integers and floats of the header are big-endian, all floats of the entries are little-endian.
 *
 * <ul>
 *   <li>header: the magic number {@code 0x4C415643} (int), the format version (int, currently 1), the dimension (int),
 *       the length in bytes of the name of the similarity function (int) and that name in UTF-8, the length in bytes
 *       of the encoder identifier (int) and that identifier in UTF-8;
 *   <li>then, appended without any separator, the entries: a 128-bit key (two longs) followed by {@code dimension}
 *       little-endian floats.
 * </ul>
 *
 * <p>The key is the first 128 bits of the SHA-256 digest of a byte that tells a passage (0) from a query (1),
 * followed by the UTF-8 bytes of the text. The same text therefore has two vectors, as models that prefix queries and
 * passages differently need. A trailing partial entry, left by a crash, is ignored and truncated when the file is opened.
 *
 * <p>Only the keys and the offsets of the entries are held in memory, about 40 bytes per vector; a vector is read from
 * the file when needed. Instances are thread-safe: lookups run concurrently, and the texts that are not in the cache
 * are encoded and appended one batch at a time.
 *
 * <p>A cache can open its encoder lazily, see {@link #openLazily(Supplier, Path, String)}: a model costs hundreds of
 * mebibytes of native memory, which a run that finds every vector in the file never needs to pay.
 */
public final class CachedEncoder implements Encoder, AutoCloseable {

    private static final int MAGIC = 0x4C415643;
    private static final int FORMAT_VERSION = 1;
    private static final byte PASSAGE_KIND = 0;
    private static final byte QUERY_KIND = 1;
    private static final String DIGEST_ALGORITHM = "SHA-256";
    private static final int KEY_BYTES = 2 * Long.BYTES;
    private static final int FIXED_HEADER_BYTES = 4 * Integer.BYTES;
    private static final int MAX_NAME_BYTES = 1 << 16;
    private static final int SCAN_CHUNK_BYTES = 1 << 20;
    private static final int INITIAL_INDEX_CAPACITY = 1 << 10;
    private static final int MAX_LOAD_DENOMINATOR = 2;

    private final int dimension;
    private final VectorSimilarityFunction similarity;
    private final Path file;
    private final Supplier<? extends Encoder> opener;
    private final boolean ownsDelegate;
    // Read and written only with appendLock held, as the delegate is needed only to compute what the file lacks.
    private @Nullable Encoder delegate;
    private final FileChannel channel;
    private final int vectorBytes;
    private final long dataStart;
    private final KeyIndex index = new KeyIndex();
    private final ReentrantReadWriteLock indexLock = new ReentrantReadWriteLock();
    private final Lock appendLock = new ReentrantLock();
    private final AtomicLong computedVectors = new AtomicLong();
    private final AtomicLong computingNanos = new AtomicLong();

    private CachedEncoder(
            Path file,
            Header header,
            Supplier<? extends Encoder> opener,
            boolean ownsDelegate,
            @Nullable Encoder delegate,
            FileChannel channel) {
        this.dimension = header.dimension();
        this.similarity = header.similarity();
        this.file = file;
        this.opener = opener;
        this.ownsDelegate = ownsDelegate;
        this.delegate = delegate;
        this.channel = channel;
        this.dataStart = header.dataStart();
        this.vectorBytes = Math.multiplyExact(dimension, Float.BYTES);
    }

    /**
     * Opens the cache stored in a file, creating the file if it does not exist.
     *
     * <p>An existing file must have been written for the same encoder: same dimension, same similarity function and
     * same identifier. A partial last entry, left by a crash, is dropped.
     *
     * @param delegate the encoder that computes the vectors that are not in the file
     * @param file the cache file; its parent directories are created
     * @param encoderId identifies the model of the delegate, for example its name; vectors of another identifier are
     *     never mixed with these
     * @return the open cache, to close when done
     * @throws IllegalArgumentException if the file is not a cache, or was written for another dimension, similarity
     *     function or encoder identifier
     * @throws UncheckedIOException if the file cannot be read or written
     */
    public static CachedEncoder open(Encoder delegate, Path file, String encoderId) {
        Objects.requireNonNull(delegate, "delegate");
        return open(() -> delegate, false, file, encoderId);
    }

    /**
     * Opens the cache stored in a file, creating the file if it does not exist, and opens the encoder only when a
     * vector is missing from the file.
     *
     * <p>The dimension and the similarity function are read from the file, so a run that finds every vector in it never
     * opens the encoder. A new file is written for the dimension and the similarity function of the encoder, which is
     * therefore opened at once. The encoder, once opened, is checked against the file as in {@link #open(Encoder, Path,
     * String)}, and is closed with this cache if it is {@link AutoCloseable}.
     *
     * @param opener opens the encoder that computes the vectors that are not in the file; called at most once
     * @param file the cache file; its parent directories are created
     * @param encoderId identifies the model of the encoder, for example its name; vectors of another identifier are
     *     never mixed with these
     * @return the open cache, to close when done
     * @throws IllegalArgumentException if the file is not a cache, or was written for another encoder identifier
     * @throws UncheckedIOException if the file cannot be read or written
     */
    public static CachedEncoder openLazily(Supplier<? extends Encoder> opener, Path file, String encoderId) {
        Objects.requireNonNull(opener, "opener");
        return open(opener, true, file, encoderId);
    }

    private static CachedEncoder open(
            Supplier<? extends Encoder> opener, boolean ownsDelegate, Path file, String encoderId) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(encoderId, "encoderId");
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            FileChannel channel = FileChannel.open(
                    file, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
            try {
                return load(opener, ownsDelegate, channel, file, encoderId);
            } catch (IOException | RuntimeException e) {
                closeQuietly(channel);
                throw e;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot open the vector cache " + file, e);
        }
    }

    private static CachedEncoder load(
            Supplier<? extends Encoder> opener, boolean ownsDelegate, FileChannel channel, Path file, String encoderId)
            throws IOException {
        CachedEncoder encoder;
        if (channel.size() == 0) {
            Encoder delegate = opener.get();
            byte[] bytes = header(delegate, encoderId);
            writeFully(channel, ByteBuffer.wrap(bytes), 0);
            Header header = new Header(delegate.dimension(), delegate.similarity(), bytes.length);
            encoder = new CachedEncoder(file, header, opener, ownsDelegate, delegate, channel);
        } else {
            Header header = readHeader(channel, file, encoderId);
            Encoder delegate = ownsDelegate ? null : opener.get();
            if (delegate != null) {
                header.requireMatch(file, delegate);
            }
            encoder = new CachedEncoder(file, header, opener, ownsDelegate, delegate, channel);
        }
        encoder.scanEntries();
        return encoder;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public VectorSimilarityFunction similarity() {
        return similarity;
    }

    /**
     * Returns the vector of a query, computed by the delegate only if the cache does not hold it.
     *
     * @param query the query text
     * @return a copy of the vector, which the caller may modify
     */
    @Override
    public float[] encodeQuery(String query) {
        Objects.requireNonNull(query, "query");
        return lookup(QUERY_KIND, List.of(query), (encoder, misses) -> List.of(encoder.encodeQuery(misses.get(0))))
                .get(0);
    }

    /**
     * Returns the vectors of passages; the passages that the cache does not hold are encoded together, in one call to
     * the delegate.
     *
     * @param passages the texts to encode
     * @return one vector per passage in the same order, copies that the caller may modify
     */
    @Override
    public List<float[]> encodePassages(List<String> passages) {
        Objects.requireNonNull(passages, "passages");
        return lookup(PASSAGE_KIND, passages, Encoder::encodePassages);
    }

    /**
     * Returns the number of vectors computed by the delegate since this cache was opened.
     *
     * @return the count, zero when everything was served from the file
     */
    public long computedVectors() {
        return computedVectors.get();
    }

    /**
     * Returns the time spent in the delegate since this cache was opened.
     *
     * @return the wall-clock time of the delegate calls, summed over threads
     */
    public Duration computingTime() {
        return Duration.ofNanos(computingNanos.get());
    }

    /**
     * Forces the vectors to disk and closes the file. The encoder given to {@link #open(Encoder, Path, String)} is not
     * closed: its owner closes it. The encoder opened by {@link #openLazily(Supplier, Path, String)} is closed if it
     * was opened.
     *
     * @throws UncheckedIOException if the data cannot be forced to disk, or the encoder cannot be closed
     */
    @Override
    public void close() {
        if (!channel.isOpen()) {
            return;
        }
        appendLock.lock();
        try (channel) {
            channel.force(true);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot close the vector cache", e);
        } finally {
            try {
                closeDelegate();
            } finally {
                appendLock.unlock();
            }
        }
    }

    private void closeDelegate() {
        if (ownsDelegate && delegate instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                throw new IllegalStateException("Cannot close the encoder of the vector cache", e);
            }
        }
    }

    private List<float[]> lookup(
            byte kind, List<String> texts, BiFunction<Encoder, List<String>, List<float[]>> computer) {
        long[] keys = new long[texts.size() * 2];
        int[] entries = new int[texts.size()];
        indexLock.readLock().lock();
        try {
            for (int i = 0; i < texts.size(); i++) {
                digest(kind, texts.get(i), keys, i);
                entries[i] = index.get(keys[2 * i], keys[2 * i + 1]);
            }
        } finally {
            indexLock.readLock().unlock();
        }
        float[][] vectors = new float[texts.size()][];
        boolean complete = true;
        for (int i = 0; i < entries.length; i++) {
            if (entries[i] >= 0) {
                vectors[i] = read(entries[i]);
            } else {
                complete = false;
            }
        }
        if (!complete) {
            computeMisses(texts, keys, vectors, computer);
        }
        return Arrays.asList(vectors);
    }

    // Serialized: a thread that waits finds, once it holds the lock, what the previous one has appended.
    private void computeMisses(
            List<String> texts,
            long[] keys,
            float[][] vectors,
            BiFunction<Encoder, List<String>, List<float[]>> computer) {
        appendLock.lock();
        try {
            Map<Key, String> misses = new LinkedHashMap<>();
            indexLock.readLock().lock();
            try {
                for (int i = 0; i < vectors.length; i++) {
                    if (vectors[i] == null) {
                        int entry = index.get(keys[2 * i], keys[2 * i + 1]);
                        if (entry >= 0) {
                            vectors[i] = read(entry);
                        } else {
                            misses.putIfAbsent(new Key(keys[2 * i], keys[2 * i + 1]), texts.get(i));
                        }
                    }
                }
            } finally {
                indexLock.readLock().unlock();
            }
            if (misses.isEmpty()) {
                return;
            }
            List<float[]> computed = compute(new ArrayList<>(misses.values()), computer);
            Map<Key, float[]> byKey = new LinkedHashMap<>();
            int next = 0;
            for (Key key : misses.keySet()) {
                byKey.put(key, computed.get(next++));
            }
            append(byKey);
            for (int i = 0; i < vectors.length; i++) {
                if (vectors[i] == null) {
                    vectors[i] = Objects.requireNonNull(byKey.get(new Key(keys[2 * i], keys[2 * i + 1])))
                            .clone();
                }
            }
        } finally {
            appendLock.unlock();
        }
    }

    private List<float[]> compute(List<String> missing, BiFunction<Encoder, List<String>, List<float[]>> computer) {
        long start = System.nanoTime();
        List<float[]> computed = computer.apply(delegate(), missing);
        computingNanos.addAndGet(System.nanoTime() - start);
        if (computed.size() != missing.size()) {
            throw new IllegalStateException(
                    "The encoder returned " + computed.size() + " vectors for " + missing.size() + " texts");
        }
        for (float[] vector : computed) {
            if (vector.length != dimension) {
                throw new IllegalStateException(
                        "The encoder returned a vector of " + vector.length + " components, expected " + dimension);
            }
        }
        computedVectors.addAndGet(missing.size());
        return computed;
    }

    // Opens the encoder the first time it is needed; the caller holds appendLock.
    private Encoder delegate() {
        Encoder open = delegate;
        if (open == null) {
            open = opener.get();
            try {
                new Header(dimension, similarity, dataStart).requireMatch(file, open);
            } catch (IllegalArgumentException e) {
                // A model that does not match is never used again, so nothing else would release its memory.
                if (open instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Exception suppressed) {
                        e.addSuppressed(suppressed);
                    }
                }
                throw e;
            }
            delegate = open;
        }
        return open;
    }

    private void append(Map<Key, float[]> entries) {
        ByteBuffer buffer = ByteBuffer.allocate(entries.size() * (KEY_BYTES + vectorBytes));
        buffer.order(ByteOrder.LITTLE_ENDIAN);
        entries.forEach((key, vector) -> {
            buffer.putLong(key.high()).putLong(key.low());
            buffer.asFloatBuffer().put(vector);
            buffer.position(buffer.position() + vectorBytes);
        });
        buffer.flip();
        try {
            long end = dataStart + (long) index.size() * (KEY_BYTES + vectorBytes);
            writeFully(channel, buffer, end);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot append to the vector cache", e);
        }
        indexLock.writeLock().lock();
        try {
            entries.keySet().forEach(key -> index.add(key.high(), key.low()));
        } finally {
            indexLock.writeLock().unlock();
        }
    }

    private float[] read(int entry) {
        ByteBuffer buffer = ByteBuffer.allocate(vectorBytes).order(ByteOrder.LITTLE_ENDIAN);
        long position = dataStart + (long) entry * (KEY_BYTES + vectorBytes) + KEY_BYTES;
        try {
            readFully(channel, buffer, position);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read from the vector cache", e);
        }
        float[] vector = new float[dimension];
        buffer.flip().asFloatBuffer().get(vector);
        return vector;
    }

    // Builds the index of the keys and drops a partial last entry.
    private void scanEntries() throws IOException {
        int entryBytes = KEY_BYTES + vectorBytes;
        long entries = (channel.size() - dataStart) / entryBytes;
        long end = dataStart + entries * entryBytes;
        if (end != channel.size()) {
            channel.truncate(end);
        }
        int entriesPerChunk = Math.max(1, SCAN_CHUNK_BYTES / entryBytes);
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
    }

    private static byte[] header(Encoder delegate, String encoderId) {
        byte[] similarity = delegate.similarity().name().getBytes(StandardCharsets.UTF_8);
        byte[] id = encoderId.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(FIXED_HEADER_BYTES + similarity.length + Integer.BYTES + id.length)
                .putInt(MAGIC)
                .putInt(FORMAT_VERSION)
                .putInt(delegate.dimension())
                .putInt(similarity.length)
                .put(similarity)
                .putInt(id.length)
                .put(id)
                .array();
    }

    // Reads the header of an existing file and checks it was written for the encoder identifier.
    private static Header readHeader(FileChannel channel, Path file, String encoderId) throws IOException {
        long size = channel.size();
        ByteBuffer fixed = ByteBuffer.allocate(FIXED_HEADER_BYTES);
        if (size < FIXED_HEADER_BYTES) {
            throw notACache(file);
        }
        readFully(channel, fixed, 0);
        fixed.flip();
        if (fixed.getInt() != MAGIC) {
            throw notACache(file);
        }
        int version = fixed.getInt();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException(
                    "The vector cache " + file + " has format version " + version + ", expected " + FORMAT_VERSION);
        }
        int dimension = fixed.getInt();
        int similarityLength = fixed.getInt();
        String similarityName = readName(channel, file, FIXED_HEADER_BYTES, similarityLength, size);
        long position = FIXED_HEADER_BYTES + (long) similarityLength;
        ByteBuffer idLength = ByteBuffer.allocate(Integer.BYTES);
        if (position + Integer.BYTES > size) {
            throw notACache(file);
        }
        readFully(channel, idLength, position);
        position += Integer.BYTES;
        int idBytes = idLength.flip().getInt();
        String id = readName(channel, file, position, idBytes, size);
        position += idBytes;
        if (!id.equals(encoderId)) {
            throw new IllegalArgumentException(
                    "The vector cache " + file + " was written by the encoder '" + id + "', not '" + encoderId + "'");
        }
        if (dimension <= 0) {
            throw notACache(file);
        }
        try {
            return new Header(dimension, VectorSimilarityFunction.valueOf(similarityName), position);
        } catch (IllegalArgumentException e) {
            throw notACache(file);
        }
    }

    private static String readName(FileChannel channel, Path file, long position, int length, long size)
            throws IOException {
        if (length < 0 || length > MAX_NAME_BYTES || position + length > size) {
            throw notACache(file);
        }
        ByteBuffer bytes = ByteBuffer.allocate(length);
        readFully(channel, bytes, position);
        return new String(bytes.array(), StandardCharsets.UTF_8);
    }

    private static IllegalArgumentException notACache(Path file) {
        return new IllegalArgumentException("Not a vector cache, or its header is damaged: " + file);
    }

    private static void digest(byte kind, String text, long[] keys, int slot) {
        try {
            MessageDigest digest = MessageDigest.getInstance(DIGEST_ALGORITHM);
            digest.update(kind);
            ByteBuffer hash = ByteBuffer.wrap(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
            keys[2 * slot] = hash.getLong();
            keys[2 * slot + 1] = hash.getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(DIGEST_ALGORITHM + " is required of every Java platform", e);
        }
    }

    private static void readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long next = position;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, next);
            if (read < 0) {
                throw new IOException("Unexpected end of the vector cache at offset " + next);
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

    private static void closeQuietly(FileChannel channel) {
        try {
            channel.close();
        } catch (IOException ignored) {
            // The original failure is the one to report.
        }
    }

    private record Key(long high, long low) {}

    /** What the file declares about its vectors, and where its entries start. */
    private record Header(int dimension, VectorSimilarityFunction similarity, long dataStart) {

        // Fails if the encoder does not produce the vectors the file holds.
        void requireMatch(Path file, Encoder encoder) {
            if (dimension != encoder.dimension()) {
                throw new IllegalArgumentException("The vector cache " + file + " holds vectors of dimension "
                        + dimension + ", but the encoder produces " + encoder.dimension());
            }
            if (similarity != encoder.similarity()) {
                throw new IllegalArgumentException("The vector cache " + file + " was written for the similarity "
                        + similarity + ", but the encoder uses " + encoder.similarity());
            }
        }
    }

    /** Open-addressing map from a 128-bit key to the position of its entry in the file; the first key wins. */
    private static final class KeyIndex {

        private long[] highs = new long[INITIAL_INDEX_CAPACITY];
        private long[] lows = new long[INITIAL_INDEX_CAPACITY];
        private int[] entries = new int[INITIAL_INDEX_CAPACITY]; // entry number + 1; 0 is an empty slot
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
}
