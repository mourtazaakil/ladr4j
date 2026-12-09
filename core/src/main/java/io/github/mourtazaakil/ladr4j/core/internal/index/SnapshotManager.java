/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import java.io.IOException;
import java.util.function.IntSupplier;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.search.ReferenceManager;
import org.jspecify.annotations.Nullable;

/**
 * Hands out {@link Snapshot}s of a corpus that is being written, and refreshes them to see recent changes.
 *
 * <p>A snapshot stays valid until it is {@linkplain #release(Object) released}, however many refreshes happen in the
 * meantime. Snapshots see changes that are not committed yet (near-real-time search).
 */
public final class SnapshotManager extends ReferenceManager<Snapshot> {

    private final IndexWriter writer;
    private final NeighborGraph graph;
    private final VectorSimilarityFunction similarity;
    private final IntSupplier ordinalCount;

    /**
     * Opens a manager whose first snapshot reflects the current state of the writer.
     *
     * @param writer the writer of the corpus
     * @param graph the neighbor graph of the corpus
     * @param similarity the function that compares vectors
     * @param ordinalCount supplies the number of ordinals assigned so far, read on every refresh
     * @throws IOException if the index cannot be read
     */
    public SnapshotManager(
            IndexWriter writer, NeighborGraph graph, VectorSimilarityFunction similarity, IntSupplier ordinalCount)
            throws IOException {
        this.writer = writer;
        this.graph = graph;
        this.similarity = similarity;
        this.ordinalCount = ordinalCount;
        this.current = Snapshot.of(DirectoryReader.open(writer), graph, similarity, ordinalCount.getAsInt());
    }

    @Override
    protected void decRef(Snapshot snapshot) throws IOException {
        snapshot.reader().decRef();
    }

    @Override
    protected @Nullable Snapshot refreshIfNeeded(Snapshot snapshot) throws IOException {
        DirectoryReader reader = DirectoryReader.openIfChanged(snapshot.reader(), writer);
        return reader == null ? null : Snapshot.of(reader, graph, similarity, ordinalCount.getAsInt());
    }

    @Override
    protected boolean tryIncRef(Snapshot snapshot) {
        return snapshot.reader().tryIncRef();
    }

    @Override
    protected int getRefCount(Snapshot snapshot) {
        return snapshot.reader().getRefCount();
    }
}
