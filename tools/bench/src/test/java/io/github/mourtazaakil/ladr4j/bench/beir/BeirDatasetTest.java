/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
    void queriesAndJudgmentsIterateInIdOrder() {
        var queries = Map.of("q3", "c", "q1", "a", "q2", "b");
        var judgments = Map.of("q2", Map.of("d1", 1), "q3", Map.of("d1", 1), "q1", Map.of("d1", 1));
        var data = new BeirDataset("sample", List.of(Document.of("d1", "t")), queries, new Qrels(judgments));

        assertThat(data.queries().keySet()).containsExactly("q1", "q2", "q3");
        assertThat(data.qrels().judgments().keySet()).containsExactly("q1", "q2", "q3");
    }

    @Test
    void withQueryLimitKeepsTheFirstQueriesByIdAndTheirJudgments() {
        var queries = Map.of("q3", "c", "q1", "a", "q2", "b");
        var judgments = Map.of("q2", Map.of("d1", 1), "q3", Map.of("d1", 1), "q1", Map.of("d1", 1));
        var data = new BeirDataset("sample", List.of(Document.of("d1", "t")), queries, new Qrels(judgments));

        var limited = data.withQueryLimit(2);

        assertThat(limited.queries().keySet()).containsExactly("q1", "q2");
        assertThat(limited.qrels().judgments().keySet()).containsExactly("q1", "q2");
        assertThat(data.withQueryLimit(3)).isSameAs(data);
    }

    @Test
    void rejectsEmptyQueriesAndJudgmentsOfUnknownQueries() {
        var corpus = List.of(Document.of("d1", "t"));
        var qrels = new Qrels(Map.of("q1", Map.of("d1", 1)));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new BeirDataset("sample", corpus, Map.of(), qrels))
                .withMessageContaining("queries");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new BeirDataset("sample", corpus, Map.of("q2", "x"), qrels))
                .withMessageContaining("q1");
    }

    @Test
    void readsJudgmentsWithoutHeaderLine(@TempDir Path directory) throws IOException {
        write(directory, "corpus.jsonl", "{\"_id\":\"d1\",\"text\":\"t\"}\n");
        write(directory, "queries.jsonl", "{\"_id\":\"q1\",\"text\":\"x\"}\n");
        write(directory, "qrels/test.tsv", "q1\td1\t1\n");

        var data = BeirDataset.load(directory, "test");

        assertThat(data.qrels().forQuery("q1")).containsOnly(entry("d1", 1));
    }

    @Test
    void rejectsAMalformedScoreOnTheFirstLine(@TempDir Path directory) throws IOException {
        write(directory, "corpus.jsonl", "{\"_id\":\"d1\",\"text\":\"t\"}\n");
        write(directory, "queries.jsonl", "{\"_id\":\"q1\",\"text\":\"x\"}\n");
        write(directory, "qrels/test.tsv", "q1\td1\t1.0\n");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> BeirDataset.load(directory, "test"))
                .withMessageContaining("malformed relevance score");
    }

    @Test
    void rejectsMissingFieldsDuplicatesAndAnEmptySplit(@TempDir Path directory) throws IOException {
        write(directory, "corpus.jsonl", "{\"_id\":\"d1\",\"text\":\"t\"}\n{\"text\":\"u\"}\n");
        write(directory, "queries.jsonl", "{\"_id\":\"q1\",\"text\":\"x\"}\n");
        write(directory, "qrels/test.tsv", "q1\td1\t1\n");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> BeirDataset.load(directory, "test"))
                .withMessageContaining("corpus.jsonl:2")
                .withMessageContaining("_id");

        write(directory, "corpus.jsonl", "{\"_id\":\"d1\",\"text\":\"t\"}\n");
        write(directory, "qrels/test.tsv", "q1\td1\t1\nq1\td1\t2\n");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> BeirDataset.load(directory, "test"))
                .withMessageContaining("q1")
                .withMessageContaining("d1");

        write(directory, "qrels/test.tsv", "query-id\tcorpus-id\tscore\nother\td1\t1\n");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> BeirDataset.load(directory, "test"))
                .withMessageContaining("test.tsv");
    }

    @Test
    void readsGradedJudgmentsOfTheSplit() {
        assertThat(dataset.qrels().forQuery("q1")).containsOnly(entry("d1", 2), entry("d2", 1), entry("d4", 0));
        assertThat(dataset.qrels().forQuery("q2")).containsOnly(entry("d3", 1));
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

    private static void write(Path directory, String name, String content) throws IOException {
        var file = directory.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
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
