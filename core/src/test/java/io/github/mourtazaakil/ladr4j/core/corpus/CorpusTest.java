/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.retrieval.ExactDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Response;
import io.github.mourtazaakil.ladr4j.core.testing.Corpora;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CorpusTest {

    private static final int DIMENSION = 64;
    private static final long SEED = 42;
    private static final Encoder ENCODER = new HashingEncoder(DIMENSION);

    /**
     * A loose lower bound of the fraction of exact nearest neighbors the graph holds. The test texts are random words,
     * whose nearest neighbors share one or two words at most and are hard to find from lexical seeds: real passages
     * score far higher, and the bound only has to fail if the graph is not built.
     */
    private static final double MIN_GRAPH_RECALL = 0.8;

    /**
     * A looser bound for the last documents of a large corpus of random words, which can only be found through
     * the graph and lexical seeds: it fails if they are not linked to their neighborhood, which a random graph would
     * miss by two orders of magnitude.
     */
    private static final double MIN_LATE_GRAPH_RECALL = 0.5;

    @TempDir
    Path path;

    @Test
    void keepsCommittedDocumentsAcrossReopening() {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            corpus.add(Corpora.randomDocuments(10, SEED));
            corpus.commit();
        }

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            assertThat(corpus.size()).isEqualTo(10);
        }
    }

    @Test
    void commitsPendingChangesOnClose() {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            corpus.add(Corpora.randomDocuments(5, SEED));
        }

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            assertThat(corpus.size()).isEqualTo(5);
        }
    }

    @Test
    void closingAfterACommitWritesNothingMore() throws IOException {
        Set<String> committed;
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            corpus.add(Corpora.randomDocuments(5, SEED));
            corpus.commit();
            committed = filesOf(path.resolve("lucene"), path.resolve("graph"));
        }

        assertThat(filesOf(path.resolve("lucene"), path.resolve("graph"))).isEqualTo(committed);
    }

    private static Set<String> filesOf(Path... directories) throws IOException {
        Set<String> names = new HashSet<>();
        for (Path directory : directories) {
            try (var files = Files.list(directory)) {
                files.map(file -> directory.getFileName() + "/" + file.getFileName())
                        .forEach(names::add);
            }
        }
        return names;
    }

    @Test
    void replacesDocumentsWithTheSameId() {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            corpus.add(List.of(Document.of("a", "first version")));
            corpus.add(List.of(Document.of("a", "second version")));

            assertThat(corpus.size()).isEqualTo(1);
            Document stored = CorpusAccess.store(corpus).read(snapshot -> snapshot.documents(new int[] {0})[0]);
            assertThat(stored.text()).isEqualTo("second version");
        }
    }

    @Test
    void loadsDocumentsInTheOrderRequested() {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            corpus.add(Corpora.randomDocuments(10, SEED));

            int[] requested = {7, 2, 9, 2, 0};
            Document[] loaded = CorpusAccess.store(corpus).read(snapshot -> snapshot.documents(requested));

            assertThat(loaded)
                    .extracting(Document::id)
                    .containsExactly(Corpora.id(7), Corpora.id(2), Corpora.id(9), Corpora.id(2), Corpora.id(0));
        }
    }

    @Test
    void deletesDocuments() {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            corpus.add(Corpora.randomDocuments(10, SEED));

            corpus.delete(List.of(Corpora.id(3), Corpora.id(7), "unknown"));

            assertThat(corpus.size()).isEqualTo(8);
        }
    }

    @Test
    void refusesToReopenWithAnotherGraphDegree() {
        Corpus.Config config = Corpus.Config.of(ENCODER);
        try (Corpus corpus = Corpus.open(path, config)) {
            corpus.add(Corpora.randomDocuments(3, SEED));
        }

        assertThatIllegalStateException()
                .isThrownBy(() -> Corpus.open(path, config.withGraphDegree(config.graphDegree() + 1)));
    }

    @Test
    void linksDocumentsToTheirNearestNeighbors() {
        int count = 300;
        int degree = 8;
        List<Document> documents = Corpora.randomDocuments(count, SEED);
        List<float[]> vectors =
                ENCODER.encodePassages(documents.stream().map(Document::text).toList());

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER).withGraphDegree(degree))) {
            // Several batches: documents of later batches must also become neighbors of earlier ones.
            for (int start = 0; start < count; start += count / 3) {
                corpus.add(documents.subList(start, start + count / 3));
            }

            double recall = CorpusAccess.store(corpus).read(snapshot -> graphRecall(snapshot, vectors, degree));

            assertThat(recall).isGreaterThan(MIN_GRAPH_RECALL);
        }
    }

    @Test
    void linksDocumentsAcrossTheSubBatchesOfOneCall() {
        int degree = 8;
        // One call large enough for the graph builder to split it into several sub-batches.
        int count = 2_500;
        int firstSubBatchSize = 500;
        int lastCount = 400;
        List<Document> documents = Corpora.randomDocuments(count, SEED);
        List<float[]> vectors =
                ENCODER.encodePassages(documents.stream().map(Document::text).toList());

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER).withGraphDegree(degree))) {
            corpus.add(documents);

            double recall = CorpusAccess.store(corpus)
                    .read(snapshot -> graphRecall(snapshot, vectors, count - lastCount, count, degree));
            // The first documents were linked before the last ones existed, and must have been offered to them.
            long linkedToLaterOnes = CorpusAccess.store(corpus)
                    .read(snapshot -> IntStream.range(0, firstSubBatchSize)
                            .flatMap(ordinal -> IntStream.of(snapshot.graph().neighbors(ordinal)))
                            .filter(neighbor -> neighbor >= count - firstSubBatchSize)
                            .count());

            assertThat(recall).isGreaterThan(MIN_LATE_GRAPH_RECALL);
            assertThat(linkedToLaterOnes).isPositive();
        }
    }

    @Test
    void rebuildingTheGraphKeepsItCloseToTheExactNeighbors() {
        int count = 300;
        int degree = 8;
        List<Document> documents = Corpora.randomDocuments(count, SEED);
        List<float[]> vectors =
                ENCODER.encodePassages(documents.stream().map(Document::text).toList());

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER).withGraphDegree(degree))) {
            corpus.add(documents);

            corpus.rebuildGraph();

            double recall = CorpusAccess.store(corpus).read(snapshot -> graphRecall(snapshot, vectors, degree));

            assertThat(recall).isGreaterThan(MIN_GRAPH_RECALL);
        }
    }

    @Test
    void mergingKeepsTheResultsAndTheCorpusWritable() {
        int batches = 4;
        int batchSize = 50;
        int limit = 10;
        List<Document> documents = Corpora.randomDocuments(batches * batchSize, SEED);
        Request request = Request.of(documents.get(7).text(), limit);

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            for (int batch = 0; batch < batches; batch++) {
                corpus.add(documents.subList(batch * batchSize, (batch + 1) * batchSize));
                corpus.commit();
            }
            List<String> before = ids(ExactDenseRetriever.of(corpus).retrieve(request));

            corpus.forceMerge();

            assertThat(corpus.size()).isEqualTo(documents.size());
            // Scores may differ in the last bit between layouts, which can swap neighbors in the ranking.
            assertThat(ids(ExactDenseRetriever.of(corpus).retrieve(request)))
                    .containsExactlyInAnyOrderElementsOf(before);
            int segments = CorpusAccess.store(corpus)
                    .read(snapshot -> snapshot.reader().leaves().size());
            assertThat(segments).isEqualTo(1);

            corpus.delete(List.of(documents.get(0).id()));
            corpus.add(List.of(Document.of("extra", documents.get(1).text())));
            assertThat(corpus.size()).isEqualTo(documents.size());
        }

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER))) {
            assertThat(corpus.size()).isEqualTo(documents.size());
        }
    }

    @Test
    void rebuildingTheGraphRemovesDeletedDocumentsFromIt() {
        int count = 200;
        int deletedCount = 20;
        int degree = 8;
        List<Document> documents = Corpora.randomDocuments(count, SEED);

        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER).withGraphDegree(degree))) {
            corpus.add(documents);
            // Added in one batch, document i has ordinal i.
            corpus.delete(documents.subList(0, deletedCount).stream()
                    .map(Document::id)
                    .toList());

            corpus.rebuildGraph();

            List<Integer> linked = CorpusAccess.store(corpus)
                    .read(snapshot -> IntStream.range(0, count)
                            .flatMap(ordinal -> IntStream.of(snapshot.graph().neighbors(ordinal)))
                            .boxed()
                            .toList());
            assertThat(linked)
                    .isNotEmpty()
                    .allSatisfy(neighbor -> assertThat(neighbor).isGreaterThanOrEqualTo(deletedCount));
        }
    }

    // Fraction of the exact nearest neighbors of every document that the graph links it to.
    private static double graphRecall(Snapshot snapshot, List<float[]> vectors, int degree) {
        return graphRecall(snapshot, vectors, 0, vectors.size(), degree);
    }

    // The same, for the documents with an ordinal from first, inclusive, to last, exclusive.
    private static double graphRecall(Snapshot snapshot, List<float[]> vectors, int first, int last, int degree) {
        int found = 0;
        for (int ordinal = first; ordinal < last; ordinal++) {
            Set<Integer> linked = new HashSet<>();
            for (int neighbor : snapshot.graph().neighbors(ordinal)) {
                linked.add(neighbor);
            }
            for (int neighbor : exactNeighbors(vectors, ordinal, degree)) {
                found += linked.contains(neighbor) ? 1 : 0;
            }
        }
        return (double) found / ((last - first) * degree);
    }

    private static List<Integer> exactNeighbors(List<float[]> vectors, int ordinal, int degree) {
        float[] vector = vectors.get(ordinal);
        List<Integer> others =
                new ArrayList<>(IntStream.range(0, vectors.size()).boxed().toList());
        others.remove(Integer.valueOf(ordinal));
        others.sort(Comparator.comparingDouble((Integer other) -> -dot(vector, vectors.get(other))));
        return others.subList(0, degree);
    }

    private static double dot(float[] left, float[] right) {
        double sum = 0;
        for (int index = 0; index < left.length; index++) {
            sum += left[index] * right[index];
        }
        return sum;
    }

    private static List<String> ids(Response response) {
        return response.hits().stream().map(hit -> hit.document().id()).toList();
    }
}
