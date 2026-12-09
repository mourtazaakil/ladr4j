/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.graph;

import java.io.IOException;
import java.util.List;
import org.apache.lucene.codecs.CodecUtil;
import org.apache.lucene.store.ChecksumIndexInput;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.IOContext;
import org.apache.lucene.store.IndexOutput;

/**
 * Reads and writes a {@link NeighborGraph} as one file.
 *
 * <p>The file starts with a Lucene codec header (format name and version) and ends with a checksum footer, verified
 * when the file is read. Between them: the degree, the number of nodes, then for each node the number of its neighbors
 * followed by their ordinals, all as variable-length integers.
 */
public final class NeighborGraphFormat {

    /** Name of the format, written in the header of every graph file. */
    static final String CODEC_NAME = "Ladr4jNeighborGraph";

    /** First version of the format. */
    static final int VERSION_START = 0;

    /** Current version of the format, written by this class. */
    static final int VERSION_CURRENT = VERSION_START;

    private static final String FILE_PREFIX = "graph-";
    private static final String FILE_EXTENSION = ".ladr4j";

    private NeighborGraphFormat() {}

    /**
     * Returns the name of the file that holds the graph of a generation.
     *
     * @param generation the generation, zero or positive
     * @return the file name
     */
    public static String fileName(long generation) {
        return FILE_PREFIX + Long.toString(generation, Character.MAX_RADIX) + FILE_EXTENSION;
    }

    /**
     * Tells whether a file name is the name of a graph file.
     *
     * @param fileName the file name
     * @return {@code true} for a graph file of any generation
     */
    public static boolean isGraphFile(String fileName) {
        return fileName.startsWith(FILE_PREFIX) && fileName.endsWith(FILE_EXTENSION);
    }

    /**
     * Writes a graph to a new file and syncs it to stable storage.
     *
     * @param graph the graph to write
     * @param directory the directory to write to
     * @param fileName the name of the file, which must not exist
     * @throws IOException if the file cannot be written
     */
    public static void write(NeighborGraph graph, Directory directory, String fileName) throws IOException {
        try (IndexOutput output = directory.createOutput(fileName, IOContext.DEFAULT)) {
            CodecUtil.writeHeader(output, CODEC_NAME, VERSION_CURRENT);
            int size = graph.size();
            output.writeVInt(graph.degree());
            output.writeVInt(size);
            for (int ordinal = 0; ordinal < size; ordinal++) {
                int[] neighbors = graph.neighbors(ordinal);
                output.writeVInt(neighbors.length);
                for (int neighbor : neighbors) {
                    output.writeVInt(neighbor);
                }
            }
            CodecUtil.writeFooter(output);
        }
        directory.sync(List.of(fileName));
        directory.syncMetaData();
    }

    /**
     * Reads a graph and verifies its checksum.
     *
     * @param directory the directory to read from
     * @param fileName the name of the file
     * @return the graph
     * @throws IOException if the file cannot be read, has an unknown format or version, or is corrupted
     */
    public static NeighborGraph read(Directory directory, String fileName) throws IOException {
        try (ChecksumIndexInput input = directory.openChecksumInput(fileName)) {
            NeighborGraph graph;
            try {
                CodecUtil.checkHeader(input, CODEC_NAME, VERSION_START, VERSION_CURRENT);
                graph = readBody(input);
            } catch (Throwable failure) {
                // Always throws: the original failure, with the result of the checksum verification attached, so that
                // a corrupted file is reported as such rather than as a confusing decoding error.
                CodecUtil.checkFooter(input, failure);
                throw new AssertionError("checkFooter must throw when given a failure", failure);
            }
            CodecUtil.checkFooter(input);
            return graph;
        }
    }

    private static NeighborGraph readBody(ChecksumIndexInput input) throws IOException {
        int degree = input.readVInt();
        int size = input.readVInt();
        NeighborGraph graph = NeighborGraph.create(degree);
        graph.grow(size);
        for (int ordinal = 0; ordinal < size; ordinal++) {
            int[] neighbors = new int[input.readVInt()];
            for (int index = 0; index < neighbors.length; index++) {
                neighbors[index] = input.readVInt();
            }
            graph.setNeighbors(ordinal, neighbors);
        }
        return graph;
    }
}
