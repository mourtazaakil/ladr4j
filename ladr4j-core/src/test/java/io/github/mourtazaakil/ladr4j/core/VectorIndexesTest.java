/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.core.Corpus.VectorIndex;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class VectorIndexesTest {

    private static final int DIMENSION = 32;
    private static final int DOCUMENT_COUNT = 40;
    private static final long SEED = 11;
    private static final Encoder ENCODER = new HashingEncoder(DIMENSION);
    private static final String VECTOR_INDEXES_KEY = "ladr4j.vector.indexes";

    @TempDir
    Path path;

    private static Corpus.Config config(VectorIndex first, VectorIndex... others) {
        return Corpus.Config.of(ENCODER).withVectorIndexes(first, others);
    }

    @Test
    void maintainsTheNeighborGraphOnlyByDefault() {
        assertThat(Corpus.Config.of(ENCODER).vectorIndexes()).containsExactly(VectorIndex.NEIGHBOR_GRAPH);
    }

    @Test
    void keepsAPrivateImmutableCopyOfTheVectorIndexes() {
        Corpus.Config config = config(VectorIndex.HNSW, VectorIndex.NEIGHBOR_GRAPH);

        assertThat(config.vectorIndexes()).containsExactlyInAnyOrder(VectorIndex.values());
        Set<VectorIndex> indexes = config.vectorIndexes();
        assertThatThrownBy(indexes::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void refusesAnEmptySetOfVectorIndexes() {
        Corpus.Config config = Corpus.Config.of(ENCODER);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Corpus.Config(
                        ENCODER,
                        config.graphDegree(),
                        Set.of(),
                        config.encodingBatchSize(),
                        config.analyzer(),
                        config.openTelemetry()));
    }

    @Test
    void refusesToReopenWithOtherVectorIndexes() {
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.NEIGHBOR_GRAPH))) {
            corpus.add(Corpora.randomDocuments(3, SEED));
        }

        assertThatIllegalStateException()
                .isThrownBy(() -> Corpus.open(path, config(VectorIndex.HNSW)))
                .withMessageContaining("vector indexes [NEIGHBOR_GRAPH]")
                .withMessageContaining("vector indexes [HNSW]");
        assertThatIllegalStateException()
                .isThrownBy(() -> Corpus.open(path, config(VectorIndex.NEIGHBOR_GRAPH, VectorIndex.HNSW)));
    }

    @Test
    void ignoresTheGraphDegreeWithoutANeighborGraph() {
        Corpus.Config config = config(VectorIndex.HNSW);
        try (Corpus corpus = Corpus.open(path, config)) {
            corpus.add(Corpora.randomDocuments(3, SEED));
        }

        try (Corpus corpus = Corpus.open(path, config.withGraphDegree(config.graphDegree() + 1))) {
            assertThat(corpus.size()).isEqualTo(3);
        }
    }

    @Test
    void writesNoGraphFileWithoutANeighborGraph() throws IOException {
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.HNSW))) {
            corpus.add(Corpora.randomDocuments(DOCUMENT_COUNT, SEED));
            corpus.commit();
        }

        try (Stream<Path> files = Files.list(path.resolve("graph"))) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void refusesToRebuildAGraphItDoesNotKeep() {
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.HNSW))) {
            assertThatIllegalStateException().isThrownBy(corpus::rebuildGraph);
        }
    }

    @Test
    void treatsACorpusCommittedBeforeVectorIndexesWereRecordedAsHoldingBoth() throws IOException {
        Corpus.Config both = config(VectorIndex.NEIGHBOR_GRAPH, VectorIndex.HNSW);
        try (Corpus corpus = Corpus.open(path, both)) {
            corpus.add(Corpora.randomDocuments(DOCUMENT_COUNT, SEED));
        }
        removeVectorIndexesFromLastCommit(path.resolve("lucene"));

        assertThatIllegalStateException().isThrownBy(() -> Corpus.open(path, config(VectorIndex.NEIGHBOR_GRAPH)));
        try (Corpus corpus = Corpus.open(path, both)) {
            assertThat(corpus.size()).isEqualTo(DOCUMENT_COUNT);
            assertThat(corpus.config().vectorIndexes()).containsExactlyInAnyOrder(VectorIndex.values());
        }
    }

    // Rewrites the last commit as an earlier release wrote it: without the record of the vector indexes.
    private static void removeVectorIndexesFromLastCommit(Path luceneDirectory) throws IOException {
        try (FSDirectory directory = FSDirectory.open(luceneDirectory);
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            Map<String, String> userData = new HashMap<>();
            writer.getLiveCommitData().forEach(entry -> userData.put(entry.getKey(), entry.getValue()));
            assertThat(userData.remove(VECTOR_INDEXES_KEY)).isNotNull();
            writer.setLiveCommitData(userData.entrySet());
            writer.commit();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    @ParameterizedTest
    @MethodSource("retrieversThatNeedHnsw")
    void refusesAnHnswRetrieverOverACorpusWithoutHnsw(Function<Corpus, Retriever> factory) {
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.NEIGHBOR_GRAPH))) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> factory.apply(corpus))
                    .withMessageContaining("HNSW")
                    .withMessageContaining("[NEIGHBOR_GRAPH]");
        }
    }

    @ParameterizedTest
    @MethodSource("retrieversThatNeedTheNeighborGraph")
    void refusesALadrRetrieverOverACorpusWithoutTheNeighborGraph(Function<Corpus, Retriever> factory) {
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.HNSW))) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> factory.apply(corpus))
                    .withMessageContaining("NEIGHBOR_GRAPH")
                    .withMessageContaining("[HNSW]");
        }
    }

    @ParameterizedTest
    @MethodSource("retrieversThatNeedNoIndex")
    void servesTheRetrieversThatNeedNoIndexOverAnyCorpus(Function<Corpus, Retriever> factory) {
        List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.HNSW))) {
            corpus.add(documents);

            Response response =
                    factory.apply(corpus).retrieve(Request.of(documents.get(3).text(), 5));

            assertThat(response.hits()).isNotEmpty();
        }
    }

    static Stream<Function<Corpus, Retriever>> retrieversThatNeedHnsw() {
        return Stream.of(HnswDenseRetriever::of, RrfHybridRetriever::of);
    }

    static Stream<Function<Corpus, Retriever>> retrieversThatNeedTheNeighborGraph() {
        return Stream.of(ProactiveLadrRetriever::of, AdaptiveLadrRetriever::of);
    }

    static Stream<Function<Corpus, Retriever>> retrieversThatNeedNoIndex() {
        return Stream.of(Bm25Retriever::of, ExactDenseRetriever::of);
    }

    @Test
    void addsAndDeletesWithoutANeighborGraph() {
        List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        try (Corpus corpus = Corpus.open(path, config(VectorIndex.HNSW))) {
            corpus.add(documents);
            corpus.delete(List.of(documents.get(0).id()));
            corpus.add(List.of(Document.of(documents.get(1).id(), "replaced")));

            assertThat(corpus.size()).isEqualTo(DOCUMENT_COUNT - 1);
        }
    }
}
