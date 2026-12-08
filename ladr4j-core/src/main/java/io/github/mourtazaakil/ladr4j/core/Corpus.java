/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraphFormat;
import io.github.mourtazaakil.ladr4j.core.internal.index.NeighborGraphUpdater;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.index.SnapshotManager;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.CommitData;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Ladr4jCodec;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.LuceneDocuments;
import io.github.mourtazaakil.ladr4j.core.internal.telemetry.Telemetry;
import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.index.Term;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A collection of {@link Document}s stored on disk, with everything LADR needs to search it: a BM25 index, the document
 * vectors, and, as {@link Config#vectorIndexes() configured}, a graph of nearest neighbors and Lucene's HNSW index.
 *
 * <p>Typical use:
 *
 * <pre>{@code
 * try (Corpus corpus = Corpus.open(path, Corpus.Config.of(encoder))) {
 *     corpus.add(documents);
 *     corpus.commit();
 *     Response response = AdaptiveLadrRetriever.of(corpus).retrieve(Request.of("query", 10));
 * }
 * }</pre>
 *
 * <p><b>Visibility.</b> Changes are visible to retrievers as soon as {@link #add} or {@link #delete} returns. They
 * are durable once {@link #commit} returns; {@link #close} commits pending changes. A crash loses the changes made since
 * the last commit and nothing else.
 *
 * <p><b>Thread-safety.</b> All methods are thread-safe. Writes are serialized; retrievals run concurrently with each
 * other and with writes.
 *
 * <p>Only one {@code Corpus} may have a given directory open at a time, in any process: Lucene's write lock enforces it.
 */
public final class Corpus implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(Corpus.class);

    private static final String LUCENE_DIRECTORY = "lucene";
    private static final String GRAPH_DIRECTORY = "graph";
    private static final int SINGLE_SEGMENT = 1;

    private final Config config;
    private final boolean keepsGraph;
    private final Directory luceneDirectory;
    private final Directory graphDirectory;
    private final IndexWriter writer;
    private final NeighborGraph graph;
    private final SnapshotManager snapshots;
    private final Telemetry telemetry;
    private final ReentrantLock writeLock = new ReentrantLock();

    private CommitData committed;
    private volatile int nextOrdinal;
    private boolean changed;
    private boolean closed;

    private Corpus(
            Config config,
            Directory luceneDirectory,
            Directory graphDirectory,
            IndexWriter writer,
            NeighborGraph graph,
            CommitData committed)
            throws IOException {
        this.config = config;
        this.keepsGraph = hasVectorIndex(VectorIndex.NEIGHBOR_GRAPH);
        this.luceneDirectory = luceneDirectory;
        this.graphDirectory = graphDirectory;
        this.writer = writer;
        this.graph = graph;
        this.committed = committed;
        this.nextOrdinal = committed.nextOrdinal();
        this.snapshots = new SnapshotManager(writer, graph, config.encoder().similarity(), () -> nextOrdinal);
        this.telemetry = Telemetry.of(config.openTelemetry());
    }

    /**
     * Opens the corpus stored in a directory, creating it if the directory is empty or does not exist.
     *
     * @param path the directory of the corpus
     * @param config the configuration
     * @return the open corpus
     * @throws IllegalStateException if the directory holds a corpus created with another vector dimension, similarity,
     *     graph degree (when it keeps a neighbor graph) or set of vector indexes, or holds something that is not a
     *     corpus
     * @throws UncheckedIOException if the directory cannot be read or written, or the corpus is open elsewhere
     */
    public static Corpus open(Path path, Config config) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(config, "config");
        Directory luceneDirectory = null;
        Directory graphDirectory = null;
        IndexWriter writer = null;
        try {
            luceneDirectory = FSDirectory.open(path.resolve(LUCENE_DIRECTORY));
            graphDirectory = FSDirectory.open(path.resolve(GRAPH_DIRECTORY));
            boolean exists = DirectoryReader.indexExists(luceneDirectory);
            CommitData committed = exists
                    ? CommitData.fromUserData(
                            SegmentInfos.readLatestCommit(luceneDirectory).getUserData())
                    : CommitData.initial(
                            config.encoder().dimension(),
                            config.encoder().similarity(),
                            config.graphDegree(),
                            config.vectorIndexes());
            checkCompatible(committed, config, path);
            NeighborGraph graph = loadGraph(graphDirectory, committed);
            if (committed.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH)) {
                deleteStaleGraphFiles(graphDirectory, committed.graphGeneration());
            }
            writer = new IndexWriter(
                    luceneDirectory,
                    new IndexWriterConfig(config.analyzer())
                            .setCodec(new Ladr4jCodec(config.vectorIndexes().contains(VectorIndex.HNSW)))
                            .setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND)
                            .setCommitOnClose(false));
            if (!exists) {
                writer.setLiveCommitData(committed.toUserData().entrySet());
                writer.commit();
            }
            return new Corpus(config, luceneDirectory, graphDirectory, writer, graph, committed);
        } catch (IOException | RuntimeException e) {
            IOUtils.closeWhileHandlingException(writer, graphDirectory, luceneDirectory);
            if (e instanceof IOException io) {
                throw new UncheckedIOException("cannot open the corpus at " + path, io);
            }
            throw (RuntimeException) e;
        }
    }

    /**
     * Returns the configuration this corpus was opened with.
     *
     * @return the configuration
     */
    public Config config() {
        return config;
    }

    /**
     * Returns the number of live documents.
     *
     * @return the number of documents, including uncommitted ones
     */
    public int size() {
        return read(snapshot -> snapshot.reader().numDocs());
    }

    /**
     * Adds documents, replacing those with the same id.
     *
     * <p>The documents are encoded in batches of {@link Config#encodingBatchSize()}, before any lock is taken, then
     * indexed and, if the corpus keeps a neighbor graph, inserted into it. Adding many documents per call is much
     * faster than adding them one by one.
     *
     * @param documents the documents to add
     * @throws IllegalStateException if the encoder returns vectors of the wrong number or dimension
     * @throws UncheckedIOException if the index cannot be written
     */
    public void add(List<Document> documents) {
        Objects.requireNonNull(documents, "documents");
        if (documents.isEmpty()) {
            return;
        }
        List<float[]> vectors = encode(documents);
        write(() -> {
            int liveBefore = size();
            int firstOrdinal = nextOrdinal;
            for (int index = 0; index < documents.size(); index++) {
                Document document = documents.get(index);
                writer.updateDocument(
                        new Term(Fields.ID, document.id()),
                        LuceneDocuments.toLucene(
                                document,
                                firstOrdinal + index,
                                vectors.get(index),
                                config.encoder().similarity()));
            }
            nextOrdinal = firstOrdinal + documents.size();
            if (keepsGraph) {
                graph.grow(nextOrdinal);
            }
            snapshots.maybeRefreshBlocking();
            if (keepsGraph) {
                Snapshot snapshot = snapshots.acquire();
                try {
                    if (liveBefore + documents.size() != snapshot.reader().numDocs()) {
                        graph.forgetWorstScores(); // Documents were replaced: their neighbors may be listed still.
                    }
                    long start = System.nanoTime();
                    NeighborGraphUpdater.insert(snapshot, config.analyzer(), firstOrdinal, documents.size());
                    telemetry.graphDuration(Duration.ofNanos(System.nanoTime() - start));
                } finally {
                    snapshots.release(snapshot);
                }
            }
        });
        telemetry.documentsAdded(documents.size());
    }

    /**
     * Deletes documents. Ids that are not in the corpus are ignored.
     *
     * @param ids the ids of the documents to delete
     * @throws UncheckedIOException if the index cannot be written
     */
    public void delete(Collection<String> ids) {
        Objects.requireNonNull(ids, "ids");
        if (ids.isEmpty()) {
            return;
        }
        Term[] terms = ids.stream().map(id -> new Term(Fields.ID, id)).toArray(Term[]::new);
        write(() -> {
            writer.deleteDocuments(terms);
            graph.forgetWorstScores();
            snapshots.maybeRefreshBlocking();
        });
        telemetry.documentsDeleted(terms.length);
    }

    /**
     * Recomputes the neighbor list of every document, in parallel, as if the documents were inserted again in ordinal
     * order, and removes deleted documents from the graph.
     *
     * <p>The graph is maintained incrementally as documents are added; rebuilding it is useful after a bulk import or
     * many deletions, when lists may hold neighbors that later documents would have displaced. Retrievals running
     * meanwhile see each list either before or after its update. The new graph is durable after the next commit.
     *
     * @throws IllegalStateException if the corpus keeps no {@linkplain VectorIndex#NEIGHBOR_GRAPH neighbor graph}
     * @throws UncheckedIOException if the index cannot be read
     */
    public void rebuildGraph() {
        if (!keepsGraph) {
            throw new IllegalStateException(
                    "the corpus keeps no neighbor graph to rebuild: its vector indexes are " + config.vectorIndexes());
        }
        write(() -> {
            snapshots.maybeRefreshBlocking();
            Snapshot snapshot = snapshots.acquire();
            try {
                long start = System.nanoTime();
                NeighborGraphUpdater.rebuild(snapshot, config.analyzer());
                telemetry.graphDuration(Duration.ofNanos(System.nanoTime() - start));
            } finally {
                snapshots.release(snapshot);
            }
        });
    }

    /**
     * Makes every change since the last commit durable, atomically.
     *
     * @throws UncheckedIOException if the corpus cannot be written
     */
    public void commit() {
        write(this::commitChanges);
    }

    /**
     * Merges the index into a single segment and commits, which includes every change since the last commit.
     *
     * <p>Searching one segment is faster than searching several, notably with the HNSW retrievers, which search each
     * segment's graph in turn. The merge is <b>expensive</b>: it rewrites the whole index, and temporarily needs disk
     * space for a second copy of the index. It rebuilds the HNSW graph of the merged segment, which is most of its cost,
     * only if {@link VectorIndex#HNSW} is enabled; vectors stored flat are copied. It also drops deleted documents. Use
     * it on a corpus that is mostly read, for example after a bulk import, not after every update.
     *
     * <p>Document ordinals and the neighbor graph are not affected: ordinals are stored with each document, not derived
     * from its position in the index. Retrievals running meanwhile keep using the segments they started with, and see
     * the merged index once it is ready. Merging an index that already has one segment and no deleted document only
     * commits. Writes wait for the merge to finish, like for any other write.
     *
     * @throws UncheckedIOException if the index cannot be rewritten or the corpus cannot be written
     */
    public void forceMerge() {
        write(() -> {
            long start = System.nanoTime();
            writer.forceMerge(SINGLE_SEGMENT);
            telemetry.mergeDuration(Duration.ofNanos(System.nanoTime() - start));
            commitChanges();
            snapshots.maybeRefreshBlocking();
        });
    }

    /**
     * Releases the resources of this corpus, after committing pending changes. Closing a closed corpus has no effect.
     *
     * @throws UncheckedIOException if pending changes cannot be committed; the corpus is closed nevertheless
     */
    @Override
    public void close() {
        writeLock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (changed) {
                    commitChanges();
                }
            } finally {
                IOUtils.close(snapshots, writer, graphDirectory, luceneDirectory);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot close the corpus", e);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Runs an operation on a snapshot of the corpus, for retrievers.
     *
     * @param operation the operation
     * @param <T> the type of the result
     * @return the result of the operation
     * @throws UncheckedIOException if the operation fails to read the index
     */
    <T> T read(SnapshotFunction<T> operation) {
        try {
            Snapshot snapshot = snapshots.acquire();
            try {
                return operation.apply(snapshot);
            } finally {
                snapshots.release(snapshot);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the corpus", e);
        }
    }

    /**
     * Checks that the corpus maintains a vector index, for a retriever that cannot work without it.
     *
     * @param index the index the retriever needs
     * @param retriever the name of the retriever, for the message
     * @throws IllegalArgumentException if the corpus does not maintain the index
     */
    void requireVectorIndex(VectorIndex index, String retriever) {
        if (!hasVectorIndex(index)) {
            throw new IllegalArgumentException(retriever + " needs the " + index + " vector index, but this corpus"
                    + " maintains " + config.vectorIndexes() + "; create the corpus with"
                    + " Corpus.Config.withVectorIndexes(...) including " + index);
        }
    }

    /** Tells whether the corpus maintains a vector index. */
    boolean hasVectorIndex(VectorIndex index) {
        return config.vectorIndexes().contains(index);
    }

    /** Returns the instrumentation of this corpus and of its retrievers. */
    Telemetry telemetry() {
        return telemetry;
    }

    private List<float[]> encode(List<Document> documents) {
        Encoder encoder = config.encoder();
        int batchSize = config.encodingBatchSize();
        List<float[]> vectors = new ArrayList<>(documents.size());
        for (int start = 0; start < documents.size(); start += batchSize) {
            List<String> texts = documents.subList(start, Math.min(start + batchSize, documents.size())).stream()
                    .map(Document::text)
                    .toList();
            List<float[]> batch = encoder.encodePassages(texts);
            if (batch.size() != texts.size()) {
                throw new IllegalStateException(
                        "the encoder returned " + batch.size() + " vectors for " + texts.size() + " passages");
            }
            for (float[] vector : batch) {
                if (vector.length != encoder.dimension()) {
                    throw new IllegalStateException("the encoder returned a vector of dimension " + vector.length
                            + " instead of " + encoder.dimension());
                }
                vectors.add(vector);
            }
        }
        return vectors;
    }

    private void write(WriteOperation operation) {
        writeLock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("the corpus is closed");
            }
            operation.run();
            changed = true;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write the corpus", e);
        } finally {
            writeLock.unlock();
        }
    }

    // Writes the graph of the next generation first, then records it in the Lucene commit: a crash in between leaves
    // the previous commit and its graph untouched.
    private void commitChanges() throws IOException {
        long start = System.nanoTime();
        long generation = committed.graphGeneration();
        if (keepsGraph) {
            generation++;
            NeighborGraphFormat.write(graph, graphDirectory, NeighborGraphFormat.fileName(generation));
        }
        CommitData next = committed.withProgress(generation, nextOrdinal);
        writer.setLiveCommitData(next.toUserData().entrySet());
        writer.commit();
        committed = next;
        changed = false;
        if (keepsGraph) {
            deleteStaleGraphFiles(graphDirectory, generation);
        }
        telemetry.commitDuration(Duration.ofNanos(System.nanoTime() - start));
    }

    private static void checkCompatible(CommitData committed, Config config, Path path) {
        Encoder encoder = config.encoder();
        boolean sameDegree = !committed.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH)
                || committed.degree() == config.graphDegree();
        if (committed.dimension() != encoder.dimension()
                || committed.similarity() != encoder.similarity()
                || !sameDegree
                || !committed.vectorIndexes().equals(config.vectorIndexes())) {
            throw new IllegalStateException("the corpus at " + path + " was created with dimension "
                    + committed.dimension() + ", similarity " + committed.similarity() + ", graph degree "
                    + committed.degree() + " and vector indexes " + committed.vectorIndexes()
                    + ", but is opened with dimension " + encoder.dimension() + ", similarity "
                    + encoder.similarity() + ", graph degree " + config.graphDegree() + " and vector indexes "
                    + config.vectorIndexes());
        }
    }

    private static NeighborGraph loadGraph(Directory graphDirectory, CommitData committed) throws IOException {
        if (!committed.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH)) {
            return NeighborGraph.create(committed.degree()); // Stays empty, and costs nothing per document.
        }
        NeighborGraph graph = committed.graphGeneration() == CommitData.NO_GRAPH
                ? NeighborGraph.create(committed.degree())
                : NeighborGraphFormat.read(graphDirectory, NeighborGraphFormat.fileName(committed.graphGeneration()));
        graph.grow(committed.nextOrdinal());
        return graph;
    }

    // Graph files of other generations are leftovers of earlier commits, or of a commit that did not complete.
    private static void deleteStaleGraphFiles(Directory graphDirectory, long currentGeneration) {
        String current = NeighborGraphFormat.fileName(currentGeneration);
        try {
            for (String file : graphDirectory.listAll()) {
                if (NeighborGraphFormat.isGraphFile(file) && !file.equals(current)) {
                    graphDirectory.deleteFile(file);
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Cannot delete stale graph files; they will be deleted on the next commit", e);
        }
    }

    /** An operation on a snapshot that may fail to read the index. */
    @FunctionalInterface
    interface SnapshotFunction<T> {
        T apply(Snapshot snapshot) throws IOException;
    }

    @FunctionalInterface
    private interface WriteOperation {
        void run() throws IOException;
    }

    /**
     * A structure over the document vectors that a corpus may maintain. The vectors themselves are always stored, and
     * {@link ExactDenseRetriever} and {@link Bm25Retriever} need no index; each structure listed here costs indexing
     * time, memory or disk space, and serves the retrievers named below.
     */
    public enum VectorIndex {

        /**
         * The LADR neighbor graph: the nearest neighbors of every document, kept up to date as documents are added. It
         * is needed by {@link ProactiveLadrRetriever} and {@link AdaptiveLadrRetriever}.
         */
        NEIGHBOR_GRAPH,

        /**
         * Lucene's HNSW index, a navigable graph built by Lucene for approximate nearest-neighbor search. It is needed
         * by {@link HnswDenseRetriever} and {@link RrfHybridRetriever}, and it is the most expensive part of building
         * and merging an index.
         */
        HNSW
    }

    /**
     * The configuration of a corpus.
     *
     * <p>The encoder's dimension and similarity, the vector indexes and, if there is a neighbor graph, its degree are
     * fixed when the corpus is created: reopening it with different values fails.
     *
     * @param encoder the encoder that turns documents and queries into vectors; owned by the caller
     * @param graphDegree the maximum number of neighbors per document in the graph; higher improves LADR's recall at the
     *     cost of memory ({@code 4 * (graphDegree + 1)} bytes per document) and indexing time; ignored without
     *     {@link VectorIndex#NEIGHBOR_GRAPH}
     * @param vectorIndexes the vector indexes the corpus maintains, never empty; without {@link VectorIndex#HNSW}
     *     vectors are stored flat, as raw values with no graph, which makes indexing and merging much cheaper; without
     *     {@link VectorIndex#NEIGHBOR_GRAPH} the corpus keeps no neighbor graph, spends no time linking documents and
     *     writes no graph file; the set is copied and unmodifiable
     * @param encodingBatchSize the number of documents encoded per call to the encoder
     * @param analyzer the analyzer of the BM25 index
     * @param openTelemetry where spans and metrics are sent; without an OpenTelemetry SDK, nothing is recorded
     */
    public record Config(
            Encoder encoder,
            int graphDegree,
            Set<VectorIndex> vectorIndexes,
            int encodingBatchSize,
            Analyzer analyzer,
            OpenTelemetry openTelemetry) {

        /** Default {@link #graphDegree()}. */
        public static final int DEFAULT_GRAPH_DEGREE = 32;

        /** Default {@link #vectorIndexes()}: the neighbor graph alone, which the LADR retrievers need. */
        public static final Set<VectorIndex> DEFAULT_VECTOR_INDEXES = Set.of(VectorIndex.NEIGHBOR_GRAPH);

        /** Default {@link #encodingBatchSize()}. */
        public static final int DEFAULT_ENCODING_BATCH_SIZE = 32;

        /**
         * Creates a configuration.
         *
         * @throws NullPointerException if an argument is {@code null}
         * @throws IllegalArgumentException if a size is not strictly positive or {@code vectorIndexes} is empty
         */
        public Config {
            Objects.requireNonNull(encoder, "encoder");
            Objects.requireNonNull(vectorIndexes, "vectorIndexes");
            Objects.requireNonNull(analyzer, "analyzer");
            Objects.requireNonNull(openTelemetry, "openTelemetry");
            Arguments.requirePositive(graphDegree, "graphDegree");
            Arguments.requirePositive(encodingBatchSize, "encodingBatchSize");
            if (vectorIndexes.isEmpty()) {
                throw new IllegalArgumentException("vectorIndexes must not be empty");
            }
            vectorIndexes = Collections.unmodifiableSet(EnumSet.copyOf(vectorIndexes));
        }

        /**
         * Creates a configuration with default values: a graph degree of {@value #DEFAULT_GRAPH_DEGREE}, the neighbor
         * graph as only vector index, batches of {@value #DEFAULT_ENCODING_BATCH_SIZE} documents, Lucene's
         * {@link StandardAnalyzer}, and the global OpenTelemetry instance if one is registered, as the OpenTelemetry
         * Java agent does, or a no-op instance otherwise. It never registers a global instance itself; pass an
         * application's instance, such as the one Spring Boot creates, with {@link #withOpenTelemetry(OpenTelemetry)}.
         *
         * @param encoder the encoder
         * @return the configuration
         */
        public static Config of(Encoder encoder) {
            return new Config(
                    encoder,
                    DEFAULT_GRAPH_DEGREE,
                    DEFAULT_VECTOR_INDEXES,
                    DEFAULT_ENCODING_BATCH_SIZE,
                    new StandardAnalyzer(),
                    GlobalOpenTelemetry.getOrNoop());
        }

        /**
         * Returns a copy with another graph degree.
         *
         * @param newGraphDegree the maximum number of neighbors per document
         * @return the new configuration
         */
        public Config withGraphDegree(int newGraphDegree) {
            return new Config(encoder, newGraphDegree, vectorIndexes, encodingBatchSize, analyzer, openTelemetry);
        }

        /**
         * Returns a copy with other vector indexes, for example {@code withVectorIndexes(NEIGHBOR_GRAPH, HNSW)} to serve
         * every retriever.
         *
         * @param first a vector index to maintain
         * @param others the other vector indexes to maintain, if any
         * @return the new configuration
         */
        public Config withVectorIndexes(VectorIndex first, VectorIndex... others) {
            return new Config(
                    encoder, graphDegree, EnumSet.of(first, others), encodingBatchSize, analyzer, openTelemetry);
        }

        /**
         * Returns a copy with another encoding batch size.
         *
         * @param newEncodingBatchSize the number of documents encoded per call to the encoder
         * @return the new configuration
         */
        public Config withEncodingBatchSize(int newEncodingBatchSize) {
            return new Config(encoder, graphDegree, vectorIndexes, newEncodingBatchSize, analyzer, openTelemetry);
        }

        /**
         * Returns a copy with another analyzer, for example a language-specific one.
         *
         * @param newAnalyzer the analyzer of the BM25 index
         * @return the new configuration
         */
        public Config withAnalyzer(Analyzer newAnalyzer) {
            return new Config(encoder, graphDegree, vectorIndexes, encodingBatchSize, newAnalyzer, openTelemetry);
        }

        /**
         * Returns a copy that sends spans and metrics to another OpenTelemetry instance.
         *
         * @param newOpenTelemetry the OpenTelemetry instance
         * @return the new configuration
         */
        public Config withOpenTelemetry(OpenTelemetry newOpenTelemetry) {
            return new Config(encoder, graphDegree, vectorIndexes, encodingBatchSize, analyzer, newOpenTelemetry);
        }
    }
}
