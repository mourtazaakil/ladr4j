/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.corpus;

import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraphFormat;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.CommitData;
import java.io.IOException;
import org.apache.lucene.store.Directory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Reads and writes the generations of the neighbor graph file. */
final class GraphFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(GraphFiles.class);

    private GraphFiles() {}

    /** Loads the graph of a commit; it stays empty, and costs nothing per document, without a neighbor graph. */
    static NeighborGraph load(Directory directory, CommitData committed) throws IOException {
        if (!committed.vectorIndexes().contains(VectorIndex.NEIGHBOR_GRAPH)) {
            return NeighborGraph.create(committed.degree());
        }
        NeighborGraph graph = committed.graphGeneration() == CommitData.NO_GRAPH
                ? NeighborGraph.create(committed.degree())
                : NeighborGraphFormat.read(directory, NeighborGraphFormat.fileName(committed.graphGeneration()));
        graph.grow(committed.nextOrdinal());
        return graph;
    }

    /** Writes the graph file of a generation. */
    static void write(NeighborGraph graph, Directory directory, long generation) throws IOException {
        NeighborGraphFormat.write(graph, directory, NeighborGraphFormat.fileName(generation));
    }

    /** Deletes the graph files of other generations: leftovers of earlier commits, or of one that did not complete. */
    static void deleteStale(Directory directory, long currentGeneration) {
        String current = NeighborGraphFormat.fileName(currentGeneration);
        try {
            for (String file : directory.listAll()) {
                if (NeighborGraphFormat.isGraphFile(file) && !file.equals(current)) {
                    directory.deleteFile(file);
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Cannot delete stale graph files; they will be deleted on the next commit", e);
        }
    }
}
