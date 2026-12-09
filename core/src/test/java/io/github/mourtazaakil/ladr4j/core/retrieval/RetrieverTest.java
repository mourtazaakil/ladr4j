/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.testing.Corpora;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RetrieverTest {

    private static final int DIMENSION = 64;
    private static final int DOCUMENT_COUNT = 500;
    private static final int LIMIT = 10;
    private static final long SEED = 7;
    private static final float SCORE_TOLERANCE = 1e-5f;

    @TempDir
    static Path path;

    private static Corpus corpus;
    private static List<Document> documents;

    @BeforeAll
    static void createCorpus() {
        documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        corpus = Corpus.open(path, everyIndex().withGraphDegree(16));
        corpus.add(documents);
    }

    // Every retriever is compared, so the corpus holds every index.
    private static Corpus.Config everyIndex() {
        return Corpus.Config.of(new HashingEncoder(DIMENSION))
                .withVectorIndexes(VectorIndex.NEIGHBOR_GRAPH, VectorIndex.HNSW);
    }

    @AfterAll
    static void closeCorpus() {
        corpus.close();
    }

    static Stream<Arguments> retrievers() {
        return Stream.of(
                retriever("BM25", Bm25Retriever::of),
                retriever("exact dense", ExactDenseRetriever::of),
                retriever("HNSW dense", HnswDenseRetriever::of),
                retriever("RRF hybrid", RrfHybridRetriever::of),
                retriever("proactive LADR", ProactiveLadrRetriever::of),
                retriever("adaptive LADR", AdaptiveLadrRetriever::of));
    }

    // The HNSW search sizes its collectors itself, from Lucene's own limits.
    static Stream<Arguments> retrieversWithoutVectorSearchLimit() {
        return Stream.of(
                retriever("BM25", Bm25Retriever::of),
                retriever("exact dense", ExactDenseRetriever::of),
                retriever("proactive LADR", ProactiveLadrRetriever::of),
                retriever("adaptive LADR", AdaptiveLadrRetriever::of));
    }

    private static Arguments retriever(String name, Function<Corpus, Retriever> factory) {
        return Arguments.argumentSet(name, factory);
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void searchTimeIsPartOfTheTotalTime(Function<Corpus, Retriever> factory) {
        Response response =
                factory.apply(corpus).retrieve(Request.of(documents.get(5).text(), LIMIT));

        assertThat(response.statistics().searchDuration())
                .isPositive()
                .isLessThanOrEqualTo(response.statistics().duration());
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void ranksTheDocumentThatMatchesTheQueryExactlyFirst(Function<Corpus, Retriever> factory) {
        Document target = documents.get(123);

        Response response = factory.apply(corpus).retrieve(Request.of(target.text(), LIMIT));

        assertThat(response.hits())
                .first()
                .extracting(hit -> hit.document().id())
                .isEqualTo(target.id());
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void returnsAtMostTheLimitInDecreasingOrderOfScore(Function<Corpus, Retriever> factory) {
        Response response =
                factory.apply(corpus).retrieve(Request.of(documents.get(5).text(), LIMIT));

        assertThat(response.hits()).hasSizeLessThanOrEqualTo(LIMIT);
        assertThat(response.hits())
                .extracting(Hit::score)
                .isSortedAccordingTo((left, right) -> Float.compare(right, left));
    }

    @ParameterizedTest
    @MethodSource("retrieversWithoutVectorSearchLimit")
    void toleratesALimitLargerThanTheCorpus(Function<Corpus, Retriever> factory) {
        Response response =
                factory.apply(corpus).retrieve(Request.of(documents.get(5).text(), Integer.MAX_VALUE));

        assertThat(response.hits()).hasSizeLessThanOrEqualTo(DOCUMENT_COUNT).isNotEmpty();
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void returnsOnlyTheDocumentsTheFilterAccepts(Function<Corpus, Retriever> factory) {
        // The query matches an odd document best: the filter must hide it and still return accepted documents.
        List<String> buckets = List.of(Corpora.bucket(0), Corpora.bucket(2));
        Filter filter = Filter.allOf(Filter.equal(Corpora.PARITY, Corpora.EVEN), Filter.anyOf(Corpora.BUCKET, buckets));
        Request request = Request.of(documents.get(123).text(), LIMIT).withFilter(filter);

        Response response = factory.apply(corpus).retrieve(request);

        assertThat(response.hits()).isNotEmpty().allSatisfy(hit -> {
            assertThat(hit.document().metadata()).containsEntry(Corpora.PARITY, Corpora.EVEN);
            assertThat(hit.document().metadata().get(Corpora.BUCKET)).isIn(buckets);
        });
    }

    @ParameterizedTest
    @MethodSource("retrievers")
    void neverReturnsDeletedDocuments(Function<Corpus, Retriever> factory, @TempDir Path otherPath) {
        List<Document> small = Corpora.randomDocuments(50, SEED);
        try (Corpus other = Corpus.open(otherPath, everyIndex())) {
            other.add(small);
            Document deleted = small.get(10);
            other.delete(List.of(deleted.id()));

            Response response = factory.apply(other).retrieve(Request.of(deleted.text(), LIMIT));

            assertThat(response.hits()).extracting(hit -> hit.document().id()).doesNotContain(deleted.id());
        }
    }

    @Test
    void ladrReturnsTheExactResultsWhenTheGraphReachesEveryDocument(@TempDir Path otherPath) {
        int count = 60;
        List<Document> small = Corpora.randomDocuments(count, SEED);
        // A degree of count - 1 links every document to every other one: any seed reaches the whole corpus.
        Corpus.Config config = Corpus.Config.of(new HashingEncoder(DIMENSION)).withGraphDegree(count - 1);
        try (Corpus complete = Corpus.open(otherPath, config)) {
            complete.add(small);
            Request request = Request.of(Corpora.randomText(new Random(SEED)), LIMIT);

            List<Float> exact = scores(ExactDenseRetriever.of(complete).retrieve(request));

            assertThat(scores(ProactiveLadrRetriever.of(complete).retrieve(request)))
                    .zipSatisfy(
                            exact,
                            (actual, expected) -> assertThat(actual).isCloseTo(expected, within(SCORE_TOLERANCE)));
            assertThat(scores(AdaptiveLadrRetriever.of(complete).retrieve(request)))
                    .zipSatisfy(
                            exact,
                            (actual, expected) -> assertThat(actual).isCloseTo(expected, within(SCORE_TOLERANCE)));
        }
    }

    @Test
    void ladrReturnsTheExactResultsWhenTheFilterIsSelective() {
        // One document in five passes: few enough for LADR to score them all rather than explore the graph.
        Request request =
                Request.of(documents.get(42).text(), LIMIT).withFilter(Filter.equal(Corpora.BUCKET, Corpora.bucket(0)));

        List<Float> exact = scores(ExactDenseRetriever.of(corpus).retrieve(request));

        assertThat(scores(ProactiveLadrRetriever.of(corpus).retrieve(request)))
                .zipSatisfy(
                        exact, (actual, expected) -> assertThat(actual).isCloseTo(expected, within(SCORE_TOLERANCE)));
        assertThat(scores(AdaptiveLadrRetriever.of(corpus).retrieve(request)))
                .zipSatisfy(
                        exact, (actual, expected) -> assertThat(actual).isCloseTo(expected, within(SCORE_TOLERANCE)));
    }

    @Test
    void ladrScoresFewerDocumentsThanExactSearch() {
        Request request = Request.of(documents.get(42).text(), LIMIT);

        Response exact = ExactDenseRetriever.of(corpus).retrieve(request);
        Response ladr = AdaptiveLadrRetriever.of(corpus).retrieve(request);

        assertThat(exact.statistics().scored()).isEqualTo(DOCUMENT_COUNT);
        assertThat(ladr.statistics().scored()).isLessThan(DOCUMENT_COUNT);
        assertThat(ladr.statistics().seeds()).isPositive();
    }

    @Test
    void ladrFallsBackToVectorSearchWhenTheQuerySharesNoWordWithTheCorpus() {
        Request request = Request.of("unknown words only", LIMIT);

        assertThat(Bm25Retriever.of(corpus).retrieve(request).hits()).isEmpty();
        assertThat(AdaptiveLadrRetriever.of(corpus).retrieve(request).hits()).isNotEmpty();
        assertThat(ProactiveLadrRetriever.of(corpus).retrieve(request).hits()).isNotEmpty();
    }

    private static List<Float> scores(Response response) {
        return response.hits().stream().map(Hit::score).toList();
    }
}
