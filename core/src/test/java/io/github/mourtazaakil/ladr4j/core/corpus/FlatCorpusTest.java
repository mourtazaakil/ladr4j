/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Ladr4jFlatVectorsFormat;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.ExactDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import io.github.mourtazaakil.ladr4j.core.retrieval.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Response;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import io.github.mourtazaakil.ladr4j.core.testing.Corpora;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.apache.lucene.codecs.KnnVectorsFormat;
import org.apache.lucene.codecs.perfield.PerFieldKnnVectorsFormat;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** A corpus whose vectors are stored flat, with no HNSW graph, which only exact search and LADR can use. */
class FlatCorpusTest {

    private static final int DIMENSION = 64;
    private static final int DOCUMENT_COUNT = 300;
    private static final int BATCH_COUNT = 3;
    private static final int LIMIT = 10;
    private static final long SEED = 5;
    private static final Encoder ENCODER = new HashingEncoder(DIMENSION);
    private static final String VECTOR_FIELD = "vector";

    @TempDir
    Path path;

    private static Corpus.Config flat() {
        return Corpus.Config.of(ENCODER).withVectorIndexes(VectorIndex.NEIGHBOR_GRAPH);
    }

    static Stream<Function<Corpus, Retriever>> retrieversWithoutHnsw() {
        return Stream.of(
                Bm25Retriever::of, ExactDenseRetriever::of, ProactiveLadrRetriever::of, AdaptiveLadrRetriever::of);
    }

    @ParameterizedTest
    @MethodSource("retrieversWithoutHnsw")
    void servesTheRetrieversThatNeedNoHnswAfterReopening(Function<Corpus, Retriever> factory) {
        List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        try (Corpus corpus = Corpus.open(path, flat())) {
            int batchSize = DOCUMENT_COUNT / BATCH_COUNT;
            for (int start = 0; start < DOCUMENT_COUNT; start += batchSize) {
                corpus.add(documents.subList(start, start + batchSize));
                corpus.commit();
            }
        }

        try (Corpus corpus = Corpus.open(path, flat())) {
            Document target = documents.get(123);

            Response response = factory.apply(corpus).retrieve(Request.of(target.text(), LIMIT));

            assertThat(corpus.size()).isEqualTo(DOCUMENT_COUNT);
            assertThat(response.hits())
                    .first()
                    .extracting(hit -> hit.document().id())
                    .isEqualTo(target.id());
        }
    }

    @Test
    void scoresVectorsExactlyAsACorpusWithAnHnswIndexDoes(@TempDir Path hnswPath) {
        List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        Request request = Request.of(documents.get(7).text(), LIMIT);
        Corpus.Config withHnsw = Corpus.Config.of(ENCODER).withVectorIndexes(VectorIndex.HNSW);
        try (Corpus flatCorpus = Corpus.open(path, flat());
                Corpus hnswCorpus = Corpus.open(hnswPath, withHnsw)) {
            flatCorpus.add(documents);
            hnswCorpus.add(documents);

            Response flatResponse = ExactDenseRetriever.of(flatCorpus).retrieve(request);
            Response hnswResponse = ExactDenseRetriever.of(hnswCorpus).retrieve(request);

            assertThat(flatResponse.hits())
                    .extracting(hit -> hit.document().id())
                    .containsExactlyElementsOf(hnswResponse.hits().stream()
                            .map(hit -> hit.document().id())
                            .toList());
        }
    }

    @Test
    void survivesAMergeAndKeepsItsVectors() {
        List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        try (Corpus corpus = Corpus.open(path, flat())) {
            int batchSize = DOCUMENT_COUNT / BATCH_COUNT;
            for (int start = 0; start < DOCUMENT_COUNT; start += batchSize) {
                corpus.add(documents.subList(start, start + batchSize));
                corpus.commit();
            }

            corpus.forceMerge();

            Response response = ExactDenseRetriever.of(corpus)
                    .retrieve(Request.of(documents.get(250).text(), LIMIT));
            assertThat(response.hits())
                    .first()
                    .extracting(hit -> hit.document().id())
                    .isEqualTo(documents.get(250).id());
        }
    }

    @Test
    void storesVectorsWithTheFlatFormat() throws IOException {
        try (Corpus corpus = Corpus.open(path, flat())) {
            corpus.add(Corpora.randomDocuments(DOCUMENT_COUNT, SEED));
        }

        try (FSDirectory directory = FSDirectory.open(path.resolve("lucene"));
                DirectoryReader reader = DirectoryReader.open(directory)) {
            for (LeafReaderContext leaf : reader.leaves()) {
                FieldInfo field = leaf.reader().getFieldInfos().fieldInfo(VECTOR_FIELD);
                assertThat(field.getAttribute(PerFieldKnnVectorsFormat.PER_FIELD_FORMAT_KEY))
                        .isEqualTo(Ladr4jFlatVectorsFormat.NAME);
                FloatVectorValues vectors = leaf.reader().getFloatVectorValues(VECTOR_FIELD);
                assertThat(vectors.size()).isEqualTo(leaf.reader().numDocs());
                assertThat(vectors.dimension()).isEqualTo(DIMENSION);
            }
        }
    }

    @Test
    void findsNothingThroughLucenesVectorSearch() throws IOException {
        try (Corpus corpus = Corpus.open(path, flat())) {
            List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
            corpus.add(documents);
            float[] query = ENCODER.encodeQuery(documents.get(0).text());

            long hits = CorpusAccess.store(corpus).read(snapshot -> {
                IndexSearcher searcher = snapshot.searcher();
                return searcher.search(new KnnFloatVectorQuery(VECTOR_FIELD, query, LIMIT), LIMIT)
                        .totalHits
                        .value();
            });

            assertThat(hits).isZero();
        }
    }

    @Test
    void findsDocumentsThroughLucenesVectorSearchWhenHnswIsEnabled() throws IOException {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER).withVectorIndexes(VectorIndex.HNSW))) {
            List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
            corpus.add(documents);
            float[] query = ENCODER.encodeQuery(documents.get(0).text());

            long hits = CorpusAccess.store(corpus)
                    .read(snapshot -> snapshot.searcher()
                            .search(new KnnFloatVectorQuery(VECTOR_FIELD, query, LIMIT), LIMIT)
                            .totalHits
                            .value());

            assertThat(hits).isPositive();
        }
    }

    @ParameterizedTest
    @MethodSource("ladrRetrievers")
    void startsFromASpreadOfDocumentsWhenTheQuerySharesNoWordWithTheCorpus(Function<Corpus, Retriever> factory) {
        Request request = Request.of("unknown words only", LIMIT);
        try (Corpus corpus = Corpus.open(path, flat())) {
            corpus.add(Corpora.randomDocuments(DOCUMENT_COUNT, SEED));
            Retriever retriever = factory.apply(corpus);

            Response first = retriever.retrieve(request);
            Response second = retriever.retrieve(request);

            assertThat(Bm25Retriever.of(corpus).retrieve(request).hits()).isEmpty();
            assertThat(first.hits()).hasSize(LIMIT);
            assertThat(first.statistics().seeds()).isEqualTo(AdaptiveLadrRetriever.Config.DEFAULT_SEED_COUNT);
            assertThat(second.hits()).isEqualTo(first.hits());
        }
    }

    @ParameterizedTest
    @MethodSource("ladrRetrievers")
    void respectsFiltersAndDeletionsWhenItStartsFromASpread(Function<Corpus, Retriever> factory) {
        List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
        Request request =
                Request.of("unknown words only", LIMIT).withFilter(Filter.equal(Corpora.PARITY, Corpora.EVEN));
        try (Corpus corpus = Corpus.open(path, flat())) {
            corpus.add(documents);
            corpus.delete(List.of(documents.get(0).id()));

            Response response = factory.apply(corpus).retrieve(request);

            assertThat(response.hits()).isNotEmpty().allSatisfy(hit -> {
                assertThat(hit.document().metadata()).containsEntry(Corpora.PARITY, Corpora.EVEN);
                assertThat(hit.document().id()).isNotEqualTo(documents.get(0).id());
            });
        }
    }

    static Stream<Function<Corpus, Retriever>> ladrRetrievers() {
        return Stream.of(ProactiveLadrRetriever::of, AdaptiveLadrRetriever::of);
    }

    @Test
    void registersTheFlatFormatForLuceneToFindByName() {
        assertThat(KnnVectorsFormat.forName(Ladr4jFlatVectorsFormat.NAME)).isInstanceOf(Ladr4jFlatVectorsFormat.class);
    }

    @Test
    void keepsAnHnswCorpusOnLucenesDefaultFormat() throws IOException {
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(ENCODER).withVectorIndexes(VectorIndex.HNSW))) {
            corpus.add(Corpora.randomDocuments(DOCUMENT_COUNT, SEED));
        }

        try (FSDirectory directory = FSDirectory.open(path.resolve("lucene"));
                DirectoryReader reader = DirectoryReader.open(directory)) {
            LeafReader leaf = reader.leaves().getFirst().reader();
            assertThat(leaf.getFieldInfos()
                            .fieldInfo(VECTOR_FIELD)
                            .getAttribute(PerFieldKnnVectorsFormat.PER_FIELD_FORMAT_KEY))
                    .isEqualTo("Lucene99HnswVectorsFormat");
        }
    }
}
