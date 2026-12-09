/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class SeedQueriesTest {

    private static final int DOCUMENT_COUNT = 200;

    /** Builds an index of {@link #DOCUMENT_COUNT} documents; the text of the document at a position is given. */
    private static DirectoryReader index(java.util.function.IntFunction<String> text) throws IOException {
        var directory = new ByteBuffersDirectory();
        try (var writer = new IndexWriter(directory, new IndexWriterConfig(new StandardAnalyzer()))) {
            for (int position = 0; position < DOCUMENT_COUNT; position++) {
                var document = new org.apache.lucene.document.Document();
                document.add(new TextField(Fields.TEXT, text.apply(position), Field.Store.NO));
                writer.addDocument(document);
            }
        }
        return DirectoryReader.open(directory);
    }

    private static Query disjunction(String... words) {
        var builder = new BooleanQuery.Builder();
        for (String word : words) {
            builder.add(new TermQuery(new Term(Fields.TEXT, word)), BooleanClause.Occur.SHOULD);
        }
        return builder.build();
    }

    private static Set<String> words(@Nullable Query query) {
        Objects.requireNonNull(query);
        if (query instanceof TermQuery term) {
            return Set.of(term.getTerm().text());
        }
        return ((BooleanQuery) query)
                .clauses().stream()
                        .map(clause -> ((TermQuery) clause.query()).getTerm().text())
                        .collect(Collectors.toSet());
    }

    @Test
    void dropsFrequentTermsWhenRareOnesExist() throws IOException {
        // "common" is in every document, "rare" in two.
        try (var reader = index(position -> position < 2 ? "common rare" : "common")) {
            Query seeds = SeedQueries.rareTerms(reader, disjunction("common", "rare"));

            assertThat(words(seeds)).containsExactly("rare");
        }
    }

    @Test
    void keepsTheRarestTermWhenEveryTermIsFrequent() throws IOException {
        // "alpha" is in every document, "beta" in half of them: both are above the frequency limit.
        try (var reader = index(position -> position % 2 == 0 ? "alpha beta" : "alpha")) {
            Query seeds = SeedQueries.rareTerms(reader, disjunction("alpha", "beta"));

            assertThat(words(seeds)).containsExactly("beta");
        }
    }

    @Test
    void keepsEveryTermWhenAllAreRare() throws IOException {
        try (var reader = index(position -> position == 0 ? "one two" : "filler")) {
            Query query = disjunction("one", "two");

            assertThat(SeedQueries.rareTerms(reader, query)).isSameAs(query);
        }
    }

    @Test
    void keepsAtMostTheRarestTerms() throws IOException {
        int termCount = SeedQueries.MAX_TERMS + 3;
        // Term i is in i + 1 documents, so a higher number is a more frequent term; all stay under the limit.
        try (var reader = index(position -> {
            List<String> present = new ArrayList<>();
            for (int term = 0; term < termCount; term++) {
                if (position <= term) {
                    present.add("t" + term);
                }
            }
            return String.join(" ", present) + " filler";
        })) {
            String[] all = new String[termCount];
            for (int term = 0; term < termCount; term++) {
                all[term] = "t" + term;
            }
            Query seeds = SeedQueries.rareTerms(reader, disjunction(all));

            assertThat(words(seeds)).containsExactlyInAnyOrder(java.util.Arrays.copyOf(all, SeedQueries.MAX_TERMS));
        }
    }

    @Test
    void dropsTermsAbsentFromTheIndexAndKeepsAQueryThatMatchesNothing() throws IOException {
        try (var reader = index(position -> position == 0 ? "present" : "filler")) {
            assertThat(words(SeedQueries.rareTerms(reader, disjunction("present", "absent"))))
                    .containsExactly("present");

            Query nothing = disjunction("absent", "missing");
            assertThat(SeedQueries.rareTerms(reader, nothing)).isSameAs(nothing);
        }
    }

    @Test
    void leavesOtherQueryShapesUnchanged() throws IOException {
        try (var reader = index(position -> "common words")) {
            Query phrase = new PhraseQuery(Fields.TEXT, "common", "words");

            assertThat(SeedQueries.rareTerms(reader, phrase)).isSameAs(phrase);
            assertThat(SeedQueries.rareTerms(reader, null)).isNull();
        }
    }
}
