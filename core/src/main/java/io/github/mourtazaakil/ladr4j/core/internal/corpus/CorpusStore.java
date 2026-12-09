/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.corpus;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.index.SnapshotManager;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.CommitData;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Ladr4jCodec;
import io.github.mourtazaakil.ladr4j.core.internal.telemetry.Telemetry;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.store.IOContext;
import org.apache.lucene.store.MMapDirectory;
import org.apache.lucene.store.ReadAdvice;
import org.apache.lucene.util.IOUtils;

/**
 * The engine of a {@link Corpus}: its Lucene index, neighbor graph and commits. Writes are serialized, reads run on
 * snapshots.
 */
public final class CorpusStore implements Closeable {

    private static final String LUCENE_DIRECTORY = "lucene";
    private static final String GRAPH_DIRECTORY = "graph";
    // Lucene 10.6 does not advise the kernel that vectors are read at random, so each page fault reads ahead for
    // nothing.
    private static final List<String> VECTOR_SUFFIXES = List.of(".vec", ".vex");

    private final Corpus.Config config;
    private final CorpusWriter writer;
    private final SnapshotManager snapshots;
    private final Telemetry telemetry;

    private CorpusStore(Corpus.Config config, CorpusWriter writer, Telemetry telemetry) {
        this.config = config;
        this.writer = writer;
        this.snapshots = writer.snapshots();
        this.telemetry = telemetry;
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
        IndexWriter indexWriter = null;
        try {
            luceneDirectory = openLuceneDirectory(path.resolve(LUCENE_DIRECTORY));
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
            indexWriter = new IndexWriter(
                    luceneDirectory,
                    new IndexWriterConfig(config.analyzer())
                            .setCodec(new Ladr4jCodec(config.vectorIndexes().contains(VectorIndex.HNSW)))
                            .setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND)
                            .setCommitOnClose(false));
            // Only the holder of the write lock may delete a graph generation it does not know.
            if (committed.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH)) {
                GraphFiles.deleteStale(graphDirectory, committed.graphGeneration());
            }
            if (!exists) {
                indexWriter.setLiveCommitData(committed.toUserData().entrySet());
                indexWriter.commit();
            }
            Telemetry telemetry = Telemetry.of(config.openTelemetry());
            return new CorpusStore(
                    config,
                    new CorpusWriter(config, luceneDirectory, graphDirectory, indexWriter, graph, committed, telemetry),
                    telemetry);
        } catch (IOException | RuntimeException e) {
            IOUtils.closeWhileHandlingException(indexWriter, graphDirectory, luceneDirectory);
            if (e instanceof IOException io) {
                throw new UncheckedIOException("cannot open the corpus at " + path, io);
            }
            throw (RuntimeException) e;
        }
    }

    // Searches read vectors at random; merges and flushes keep Lucene's default advice.
    private static Directory openLuceneDirectory(Path path) throws IOException {
        Directory directory = FSDirectory.open(path);
        if (directory instanceof MMapDirectory mapped) {
            mapped.setReadAdvice((name, context) -> context.context() == IOContext.Context.DEFAULT
                            && VECTOR_SUFFIXES.stream().anyMatch(name::endsWith)
                    ? Optional.of(ReadAdvice.RANDOM)
                    : Optional.empty());
        }
        return directory;
    }

    /**
     * Returns the configuration the corpus was opened with.
     *
     * @return the configuration
     */
    public Corpus.Config config() {
        return config;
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
        writer.add(documents);
    }

    /**
     * Deletes documents; ids that are not in the corpus are ignored.
     *
     * @param ids the ids of the documents to delete
     * @throws UncheckedIOException if the index cannot be written
     */
    public void delete(Collection<String> ids) {
        writer.delete(ids);
    }

    /** Recomputes the neighbor list of every document. */
    public void rebuildGraph() {
        writer.rebuildGraph();
    }

    /** Makes every change since the last commit durable, atomically. */
    public void commit() {
        writer.commit();
    }

    /** Merges the index into a single segment and commits. */
    public void forceMerge() {
        writer.forceMerge();
    }

    /** Commits pending changes and releases the resources; closing a closed store has no effect. */
    @Override
    public void close() {
        writer.close();
    }
}
