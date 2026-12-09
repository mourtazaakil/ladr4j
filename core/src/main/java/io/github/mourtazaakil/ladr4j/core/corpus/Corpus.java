/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.corpus;

import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusStore;
import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;

/**
 * A collection of {@link Document}s stored on disk, with everything LADR needs to search it: a BM25 index, the document
 * vectors, and, as {@link Config#vectorIndexes() configured}, a graph of nearest neighbors and Lucene's HNSW index.
 *
 * <pre>{@code
 * try (Corpus corpus = Corpus.open(path, Corpus.Config.of(encoder))) {
 *     corpus.add(documents);
 *     corpus.commit();
 *     Response response = AdaptiveLadrRetriever.of(corpus).retrieve(Request.of("query", 10));
 * }
 * }</pre>
 *
 * <p>Changes are visible to retrievers once {@link #add} or {@link #delete} returns, and durable once {@link #commit}
 * or {@link #close} returns; a crash loses only the changes since the last commit. Thread-safe: writes are serialized,
 * retrievals run concurrently with each other and with writes. Only one {@code Corpus} may open a directory at a time,
 * in any process.
 */
public final class Corpus implements AutoCloseable {

    static {
        CorpusAccess.install(corpus -> corpus.store);
    }

    private final CorpusStore store;

    private Corpus(CorpusStore store) {
        this.store = store;
    }

    /**
     * Opens the corpus stored in a directory, creating it if the directory is empty or does not exist.
     *
     * @param path the directory of the corpus
     * @param config the configuration
     * @return the open corpus
     * @throws IllegalStateException if the directory holds something other than a corpus with the same dimension,
     *     similarity, graph degree and vector indexes
     * @throws UncheckedIOException if the directory cannot be read or written, or the corpus is open elsewhere
     */
    public static Corpus open(Path path, Config config) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(config, "config");
        return new Corpus(CorpusStore.open(path, config));
    }

    /**
     * Returns the configuration this corpus was opened with.
     *
     * @return the configuration
     */
    public Config config() {
        return store.config();
    }

    /**
     * Returns the number of live documents.
     *
     * @return the number of documents, including uncommitted ones
     */
    public int size() {
        return store.size();
    }

    /**
     * Adds documents, replacing those with the same id; many documents per call is much faster than one by one.
     *
     * <p>Documents are encoded in batches of {@link Config#encodingBatchSize()} before any lock is taken.
     *
     * @param documents the documents to add
     * @throws IllegalStateException if the encoder returns vectors of the wrong number or dimension
     * @throws UncheckedIOException if the index cannot be written
     */
    public void add(List<Document> documents) {
        Objects.requireNonNull(documents, "documents");
        store.add(documents);
    }

    /**
     * Deletes documents. Ids that are not in the corpus are ignored.
     *
     * @param ids the ids of the documents to delete
     * @throws UncheckedIOException if the index cannot be written
     */
    public void delete(Collection<String> ids) {
        Objects.requireNonNull(ids, "ids");
        store.delete(ids);
    }

    /**
     * Recomputes every neighbor list in parallel and drops deleted documents from the graph.
     *
     * <p>Useful after a bulk import or many deletions; retrievals running meanwhile see each list before or after its
     * update. The new graph is durable after the next commit.
     *
     * @throws IllegalStateException if the corpus keeps no {@linkplain VectorIndex#NEIGHBOR_GRAPH neighbor graph}
     * @throws UncheckedIOException if the index cannot be read
     */
    public void rebuildGraph() {
        store.rebuildGraph();
    }

    /**
     * Makes every change since the last commit durable, atomically.
     *
     * @throws UncheckedIOException if the corpus cannot be written
     */
    public void commit() {
        store.commit();
    }

    /**
     * Merges the index into a single segment, which searches faster, and commits.
     *
     * <p>The merge is expensive: it rewrites the whole index, needs disk space for a second copy and rebuilds the HNSW
     * graph, so use it on a mostly-read corpus, after a bulk import. The neighbor graph is kept; writes wait for the
     * merge.
     *
     * @throws UncheckedIOException if the index cannot be rewritten or the corpus cannot be written
     */
    public void forceMerge() {
        store.forceMerge();
    }

    /**
     * Releases the resources of this corpus, after committing pending changes. Closing a closed corpus has no effect.
     *
     * @throws UncheckedIOException if pending changes cannot be committed; the corpus is closed nevertheless
     */
    @Override
    public void close() {
        store.close();
    }

    /**
     * The configuration of a corpus; the encoder's dimension and similarity, the vector indexes and the graph degree
     * are fixed when the corpus is created.
     *
     * @param encoder the encoder that turns documents and queries into vectors; owned by the caller
     * @param graphDegree the maximum number of neighbors per document in the graph; higher improves LADR's recall at the
     *     cost of {@code 4 * (graphDegree + 1)} bytes per document and indexing time
     * @param vectorIndexes the vector indexes the corpus maintains, not empty; each one omitted makes indexing cheaper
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
         * Creates a configuration with the {@code DEFAULT_*} values, Lucene's {@link StandardAnalyzer} and the global
         * OpenTelemetry instance, or a no-op one if none is registered.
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
