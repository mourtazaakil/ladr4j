/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * The corpus state recorded in each Lucene commit, next to the documents it describes.
 *
 * <p>Because it is written by the same atomic operation as the documents, the graph generation and the next ordinal can
 * never disagree with the committed documents.
 *
 * @param formatVersion the version of the corpus format
 * @param graphGeneration the generation of the graph file that matches this commit, or {@link #NO_GRAPH}
 * @param nextOrdinal the ordinal the next added document receives
 * @param dimension the number of components of every vector
 * @param similarity the function that compares vectors
 * @param degree the maximum number of neighbors per node of the graph; meaningful only if the corpus keeps a neighbor
 *     graph
 * @param vectorIndexes the vector indexes the corpus maintains, never empty
 */
public record CommitData(
        int formatVersion,
        long graphGeneration,
        int nextOrdinal,
        int dimension,
        VectorSimilarityFunction similarity,
        int degree,
        Set<VectorIndex> vectorIndexes) {

    /** Version of the corpus format written by this release. */
    public static final int FORMAT_VERSION_CURRENT = 1;

    /** Graph generation of a corpus that has never been committed with a graph. */
    public static final long NO_GRAPH = -1;

    private static final String INDEX_SEPARATOR = ",";

    private static final String FORMAT_VERSION = "ladr4j.format.version";
    private static final String GRAPH_GENERATION = "ladr4j.graph.generation";
    private static final String NEXT_ORDINAL = "ladr4j.ordinal.next";
    private static final String DIMENSION = "ladr4j.vector.dimension";
    private static final String SIMILARITY = "ladr4j.vector.similarity";
    private static final String DEGREE = "ladr4j.graph.degree";
    private static final String VECTOR_INDEXES = "ladr4j.vector.indexes";

    /**
     * Creates the state of a corpus, keeping its own copy of the vector indexes.
     *
     * @throws IllegalArgumentException if {@code vectorIndexes} is empty
     */
    public CommitData {
        if (vectorIndexes.isEmpty()) {
            throw new IllegalArgumentException("a corpus keeps at least one vector index");
        }
        vectorIndexes = Collections.unmodifiableSet(EnumSet.copyOf(vectorIndexes));
    }

    /**
     * Returns the state of a new, empty corpus.
     *
     * @param dimension the number of components of every vector
     * @param similarity the function that compares vectors
     * @param degree the maximum number of neighbors per node
     * @param vectorIndexes the vector indexes the corpus maintains
     * @return the initial state
     */
    public static CommitData initial(
            int dimension, VectorSimilarityFunction similarity, int degree, Set<VectorIndex> vectorIndexes) {
        return new CommitData(FORMAT_VERSION_CURRENT, NO_GRAPH, 0, dimension, similarity, degree, vectorIndexes);
    }

    /**
     * Reads the state from the user data of a Lucene commit.
     *
     * @param userData the commit user data
     * @return the state
     * @throws IllegalStateException if the commit was not written by ladr4j, or by an unsupported version, or names a
     *     vector index this release does not know
     */
    public static CommitData fromUserData(Map<String, String> userData) {
        int formatVersion = Integer.parseInt(required(userData, FORMAT_VERSION));
        if (formatVersion != FORMAT_VERSION_CURRENT) {
            throw new IllegalStateException(
                    "unsupported corpus format " + formatVersion + ", expected " + FORMAT_VERSION_CURRENT);
        }
        return new CommitData(
                formatVersion,
                Long.parseLong(required(userData, GRAPH_GENERATION)),
                Integer.parseInt(required(userData, NEXT_ORDINAL)),
                Integer.parseInt(required(userData, DIMENSION)),
                VectorSimilarityFunction.valueOf(required(userData, SIMILARITY)),
                Integer.parseInt(required(userData, DEGREE)),
                parseVectorIndexes(required(userData, VECTOR_INDEXES)));
    }

    /**
     * Writes the state as Lucene commit user data.
     *
     * @return the commit user data
     */
    public Map<String, String> toUserData() {
        return Map.of(
                FORMAT_VERSION, Integer.toString(formatVersion),
                GRAPH_GENERATION, Long.toString(graphGeneration),
                NEXT_ORDINAL, Integer.toString(nextOrdinal),
                DIMENSION, Integer.toString(dimension),
                SIMILARITY, similarity.name(),
                DEGREE, Integer.toString(degree),
                VECTOR_INDEXES,
                        vectorIndexes.stream().map(VectorIndex::name).collect(Collectors.joining(INDEX_SEPARATOR)));
    }

    /**
     * Returns a copy with another graph generation and next ordinal.
     *
     * @param newGraphGeneration the graph generation
     * @param newNextOrdinal the next ordinal
     * @return the new state
     */
    public CommitData withProgress(long newGraphGeneration, int newNextOrdinal) {
        return new CommitData(
                formatVersion, newGraphGeneration, newNextOrdinal, dimension, similarity, degree, vectorIndexes);
    }

    /**
     * Checks that a configuration can open the corpus this state describes.
     *
     * @param newDimension the vector dimension of the encoder
     * @param newSimilarity the vector similarity of the encoder
     * @param newDegree the graph degree of the configuration
     * @param newVectorIndexes the vector indexes of the configuration
     * @param path the directory of the corpus, for the message
     * @throws IllegalStateException if the corpus was created with other values
     */
    public void requireCompatible(
            int newDimension,
            VectorSimilarityFunction newSimilarity,
            int newDegree,
            Set<VectorIndex> newVectorIndexes,
            Path path) {
        boolean sameDegree = !vectorIndexes.contains(VectorIndex.NEIGHBOR_GRAPH) || degree == newDegree;
        if (dimension != newDimension
                || similarity != newSimilarity
                || !sameDegree
                || !vectorIndexes.equals(newVectorIndexes)) {
            throw new IllegalStateException(String.format(
                    Locale.ROOT,
                    "the corpus at %s was created with %s but is opened with %s",
                    path,
                    describe(dimension, similarity, degree, vectorIndexes),
                    describe(newDimension, newSimilarity, newDegree, newVectorIndexes)));
        }
    }

    private static Set<VectorIndex> parseVectorIndexes(String value) {
        try {
            return Arrays.stream(value.split(INDEX_SEPARATOR))
                    .map(VectorIndex::valueOf)
                    .collect(Collectors.toCollection(() -> EnumSet.noneOf(VectorIndex.class)));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "the corpus has vector indexes '" + value + "', expected some of "
                            + EnumSet.allOf(VectorIndex.class),
                    e);
        }
    }

    private static String required(Map<String, String> userData, String key) {
        String value = userData.get(key);
        if (value == null) {
            throw new IllegalStateException("the last commit has no '" + key + "', expected a ladr4j corpus");
        }
        return value;
    }

    private static String describe(
            int dimension, VectorSimilarityFunction similarity, int degree, Set<VectorIndex> indexes) {
        return String.format(
                Locale.ROOT,
                "dimension %d, similarity %s, graph degree %d, vector indexes %s",
                dimension,
                similarity,
                degree,
                indexes);
    }
}
