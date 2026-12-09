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
import io.github.mourtazaakil.ladr4j.core.internal.lucene.LuceneDocuments;
import io.github.mourtazaakil.ladr4j.core.internal.telemetry.Telemetry;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.store.Directory;
import org.apache.lucene.util.IOUtils;

/** The write path of a {@link CorpusStore}: serialized changes, graph upkeep and commits. */
final class CorpusWriter implements Closeable {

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

    CorpusWriter(
            Corpus.Config config,
            Directory luceneDirectory,
            Directory graphDirectory,
            IndexWriter writer,
            NeighborGraph graph,
            CommitData committed,
            Telemetry telemetry)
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
        this.telemetry = telemetry;
    }

    @FunctionalInterface
    private interface WriteOperation {
        void run() throws IOException;
    }

    SnapshotManager snapshots() {
        return snapshots;
    }

    /**
     * Adds documents, replacing those with the same id. They are encoded before any lock is taken.
     *
     * @param documents the documents to add
     * @throws IllegalStateException if the encoder returns vectors of the wrong number or dimension
     * @throws UncheckedIOException if the index cannot be written
     */
    void add(List<Document> documents) {
        if (documents.isEmpty()) {
            return;
        }
        List<float[]> vectors = PassageVectors.encode(config, documents);
        write(() -> {
            int liveBefore = liveDocuments();
            int firstOrdinal = nextOrdinal;
            // Converted first: a document that cannot be indexed must leave the index and the ordinals untouched.
            List<org.apache.lucene.document.Document> converted = IntStream.range(0, documents.size())
                    .mapToObj(index -> LuceneDocuments.toLucene(
                            documents.get(index),
                            firstOrdinal + index,
                            vectors.get(index),
                            config.encoder().similarity()))
                    .toList();
            changed = true;
            for (int index = 0; index < documents.size(); index++) {
                writer.updateDocument(new Term(Fields.ID, documents.get(index).id()), converted.get(index));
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
    void delete(Collection<String> ids) {
        if (ids.isEmpty()) {
            return;
        }
        Term[] terms = ids.stream().map(id -> new Term(Fields.ID, id)).toArray(Term[]::new);
        write(() -> {
            changed = true;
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
    void rebuildGraph() {
        if (!keepsGraph) {
            throw new IllegalStateException(
                    "the corpus keeps no neighbor graph to rebuild: its vector indexes are " + config.vectorIndexes());
        }
        write(() -> {
            changed = true;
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
    void commit() {
        write(() -> {
            if (changed) {
                commitChanges();
            }
        });
    }

    /**
     * Merges the index into a single segment and commits.
     *
     * @throws UncheckedIOException if the index cannot be rewritten or the corpus cannot be written
     */
    void forceMerge() {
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

    private int liveDocuments() throws IOException {
        Snapshot snapshot = snapshots.acquire();
        try {
            return snapshot.reader().numDocs();
        } finally {
            snapshots.release(snapshot);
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
        }
        CommitData next = committed.withProgress(generation, nextOrdinal);
        try {
            if (keepsGraph) {
                GraphFiles.write(graph, graphDirectory, generation);
            }
            writer.setLiveCommitData(next.toUserData().entrySet());
            writer.commit();
        } catch (IOException | RuntimeException e) {
            if (keepsGraph) {
                GraphFiles.deleteStale(graphDirectory, committed.graphGeneration()); // Lets a retry write it again.
            }
            throw e;
        }
        committed = next;
        changed = false;
        if (keepsGraph) {
            GraphFiles.deleteStale(graphDirectory, generation);
        }
        telemetry.commitDuration(Duration.ofNanos(System.nanoTime() - start));
    }
}
