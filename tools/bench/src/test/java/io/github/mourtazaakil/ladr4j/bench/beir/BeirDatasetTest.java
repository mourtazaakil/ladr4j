/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BeirDatasetTest {

    private static final int CORPUS_SIZE = 100;
    private static final List<String> JUDGED = List.of("d010", "d020", "d030");

    private static BeirDataset dataset;

    @BeforeAll
    static void loadFixture() throws URISyntaxException {
        var directory = Path.of(Objects.requireNonNull(BeirDatasetTest.class.getResource("/beir/tiny"))
                .toURI());
        dataset = BeirDataset.load(directory, "test");
    }

    @Test
    void joinsTitleAndTextAsBeirDoes() {
        assertThat(dataset.name()).isEqualTo("tiny");
        assertThat(dataset.corpus())
                .containsExactly(
                        Document.of("d1", "First title First text."),
                        Document.of("d2", "Second text without title."),
                        Document.of("d3", "Only a title"),
                        Document.of("d4", "Fourth Fourth text."));
    }

    @Test
    void keepsOnlyQueriesWithJudgmentsInTheSplit() {
        assertThat(dataset.queries()).containsOnlyKeys("q1", "q2").containsEntry("q1", "first query");
    }

    @Test
    void readsGradedJudgmentsOfTheSplit() {
        assertThat(dataset.qrels().judgments("q1")).containsOnly(entry("d1", 2), entry("d2", 1), entry("d4", 0));
        assertThat(dataset.qrels().judgments("q2")).containsOnly(entry("d3", 1));
    }

    @Test
    void corpusLimitKeepsEveryJudgedDocumentWhateverItsScore() {
        assertThat(ids(sample().withCorpusLimit(JUDGED.size()))).containsExactlyElementsOf(JUDGED);
        assertThat(ids(sample().withCorpusLimit(1))).containsExactlyElementsOf(JUDGED);
    }

    @Test
    void corpusLimitFillsWithDistractorsUpToTheCountInCorpusOrder() {
        var limited = sample().withCorpusLimit(20);
        assertThat(ids(limited)).hasSize(20).containsAll(JUDGED).isSorted();
        assertThat(limited.queries()).isEqualTo(sample().queries());
        assertThat(limited.qrels()).isEqualTo(sample().qrels());
    }

    @Test
    void corpusLimitIsDeterministicAndNested() {
        var small = ids(sample().withCorpusLimit(20));
        assertThat(ids(sample().withCorpusLimit(20))).isEqualTo(small);
        assertThat(ids(sample().withCorpusLimit(40))).containsAll(small);
    }

    @Test
    void corpusLimitReturnsTheSameDatasetWhenTheCorpusIsNotLarger() {
        var dataset = sample();
        assertThat(dataset.withCorpusLimit(CORPUS_SIZE)).isSameAs(dataset);
        assertThat(dataset.withCorpusLimit(CORPUS_SIZE + 1)).isSameAs(dataset);
    }

    @Test
    void corpusLimitMustBeStrictlyPositive() {
        assertThatIllegalArgumentException().isThrownBy(() -> sample().withCorpusLimit(0));
    }

    @Test
    void spareQueriesAreThoseTheLimitLeavesOutLastIdFirst() {
        var queries = Map.of("q1", "one", "q2", "two", "q3", "three", "q4", "four");
        var judgments =
                Map.of("q1", Map.of("d1", 1), "q2", Map.of("d1", 1), "q3", Map.of("d1", 1), "q4", Map.of("d1", 1));
        var all = new BeirDataset("sample", List.of(Document.of("d1", "text")), queries, new Qrels(judgments));

        assertThat(all.spareQueries(all.withQueryLimit(2))).containsExactly("four", "three");
        assertThat(all.spareQueries(all)).isEmpty();
    }

    private static BeirDataset sample() {
        var corpus = IntStream.range(0, CORPUS_SIZE)
                .mapToObj(i -> Document.of(String.format(Locale.ROOT, "d%03d", i), "text " + i))
                .toList();
        var judgments = Map.of("q1", Map.of("d010", 0, "d020", 1, "d030", 2));
        return new BeirDataset("sample", corpus, Map.of("q1", "query"), new Qrels(judgments));
    }

    private static List<String> ids(BeirDataset data) {
        return data.corpus().stream().map(Document::id).toList();
    }

    private static Entry<String, Integer> entry(String documentId, int relevance) {
        return Map.entry(documentId, relevance);
    }
}
