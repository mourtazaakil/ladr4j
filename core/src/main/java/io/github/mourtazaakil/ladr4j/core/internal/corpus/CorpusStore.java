/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.corpus;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.index.NeighborGraphUpdater;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.index.SnapshotManager;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.CommitData;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Ladr4jCodec;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.LuceneDocuments;
import io.github.mourtazaakil.ladr4j.core.internal.telemetry.Telemetry;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.index.Term;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.IOUtils;

/**
 * The engine of a {@link Corpus}: its Lucene index, neighbor graph and commits. Writes are serialized, reads run on
 * snapshots.
 */
public final class CorpusStore implements Closeable {

    private static final String LUCENE_DIRECTORY = "lucene";
    private static final String GRAPH_DIRECTORY = "graph";
    private static final int SINGLE_SEGMENT = 1;

    private final Corpus.Config config;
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

    private CorpusStore(
            Corpus.Config config,
            Directory luceneDirectory,
            Directory graphDirectory,
            IndexWriter writer,
            NeighborGraph graph,
            CommitData committed)
            throws IOException {
        this.config = config;
        this.keepsGraph = config.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH);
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
     * An operation on a snapshot that may fail to read the index.
     *
     * @param <T> the type of the result
     */
    @FunctionalInterface
    public interface SnapshotFunction<T> {

        /**
         * Applies the operation.
         *
         * @param snapshot the snapshot
         * @return the result
         * @throws IOException if the index cannot be read
         */
        T apply(Snapshot snapshot) throws IOException;
    }

    @FunctionalInterface
    private interface WriteOperation {
        void run() throws IOException;
    }

    /**
     * Opens the store in a directory, creating it if the directory is empty or does not exist.
     *
     * @param path the directory of the corpus
     * @param config the configuration
     * @return the open store
     * @throws IllegalStateException if the directory holds an incompatible corpus, or something that is not a corpus
     * @throws UncheckedIOException if the directory cannot be read or written, or the corpus is open elsewhere
     */
    public static CorpusStore open(Path path, Corpus.Config config) {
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
            committed.requireCompatible(
                    config.encoder().dimension(),
                    config.encoder().similarity(),
                    config.graphDegree(),
                    config.vectorIndexes(),
                    path);
            NeighborGraph graph = GraphFiles.load(graphDirectory, committed);
            if (committed.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH)) {
                GraphFiles.deleteStale(graphDirectory, committed.graphGeneration());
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
            return new CorpusStore(config, luceneDirectory, graphDirectory, writer, graph, committed);
        } catch (IOException | RuntimeException e) {
            IOUtils.closeWhileHandlingException(writer, graphDirectory, luceneDirectory);
            if (e instanceof IOException io) {
                throw new UncheckedIOException("cannot open the corpus at " + path, io);
            }
            throw (RuntimeException) e;
        }
    }

    /**
     * Returns the instrumentation of the corpus and of its retrievers.
     *
     * @return the telemetry
     */
    public Telemetry telemetry() {
        return telemetry;
    }

    /**
     * Runs an operation on a snapshot of the corpus.
     *
     * @param operation the operation
     * @param <T> the type of the result
     * @return the result of the operation
     * @throws UncheckedIOException if the operation fails to read the index
     */
    public <T> T read(SnapshotFunction<T> operation) {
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
     * Returns the number of live documents, including uncommitted ones.
     *
     * @return the number of documents
     */
    public int size() {
        return read(snapshot -> snapshot.reader().numDocs());
    }

    /**
     * Adds documents, replacing those with the same id. They are encoded before any lock is taken.
     *
     * @param documents the documents to add
     * @throws IllegalStateException if the encoder returns vectors of the wrong number or dimension
     * @throws UncheckedIOException if the index cannot be written
     */
    public void add(List<Document> documents) {
        if (documents.isEmpty()) {
            return;
        }
        List<float[]> vectors = PassageVectors.encode(config, documents);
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
                linkNewDocuments(liveBefore, firstOrdinal, documents.size());
            }
        });
        telemetry.documentsAdded(documents.size());
    }

    /**
     * Deletes documents; ids that are not in the corpus are ignored.
     *
     * @param ids the ids of the documents to delete
     * @throws UncheckedIOException if the index cannot be written
     */
    public void delete(Collection<String> ids) {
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
     * Recomputes the neighbor list of every document.
     *
     * @throws IllegalStateException if the corpus keeps no neighbor graph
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
     * Merges the index into a single segment and commits.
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
     * Commits pending changes and releases the resources; closing a closed store has no effect.
     *
     * @throws UncheckedIOException if pending changes cannot be committed; the store is closed nevertheless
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

    private void linkNewDocuments(int liveBefore, int firstOrdinal, int count) throws IOException {
        Snapshot snapshot = snapshots.acquire();
        try {
            if (liveBefore + count != snapshot.reader().numDocs()) {
                graph.forgetWorstScores(); // Documents were replaced: their neighbors may be listed still.
            }
            long start = System.nanoTime();
            NeighborGraphUpdater.insert(snapshot, config.analyzer(), firstOrdinal, count);
            telemetry.graphDuration(Duration.ofNanos(System.nanoTime() - start));
        } finally {
            snapshots.release(snapshot);
        }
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
            GraphFiles.write(graph, graphDirectory, generation);
        }
        CommitData next = committed.withProgress(generation, nextOrdinal);
        writer.setLiveCommitData(next.toUserData().entrySet());
        writer.commit();
        committed = next;
        changed = false;
        if (keepsGraph) {
            GraphFiles.deleteStale(graphDirectory, generation);
        }
        telemetry.commitDuration(Duration.ofNanos(System.nanoTime() - start));
    }
}
