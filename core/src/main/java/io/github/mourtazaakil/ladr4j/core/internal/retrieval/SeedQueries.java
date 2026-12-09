/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.retrieval;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.jspecify.annotations.Nullable;

/**
 * Narrows the lexical query of a LADR search to the terms that are worth a seed search.
 *
 * <p>Seeds only have to land in the right region of the vector space: the exploration that follows ranks every
 * candidate with the vector of the query. A frequent term says little about that region, yet it makes BM25 walk long
 * postings lists. {@link #rareTerms} therefore keeps the rarest terms of the query. This only concerns seeding: the
 * BM25 retriever and the hybrid retriever still score every term of the query.
 */
final class SeedQueries {

    /**
     * Terms found in more than this fraction of the documents are not used to find seeds. Such a term behaves like a
     * stopword: it matches too many documents to tell the relevant region apart, and walking its postings is the
     * main cost of the seed search. The value was chosen on a corpus of question passages (Quora) as the
     * largest fraction that kept the quality of the seeds.
     */
    static final double MAX_DOC_FREQUENCY_RATIO = 0.05;

    /**
     * The most terms used to find seeds. The rarest terms carry most of the signal, and every further term adds
     * postings to walk for a seed set that is already full; ten covers the content words of a typical query.
     */
    static final int MAX_TERMS = 10;

    private SeedQueries() {}

    /**
     * Returns the query that finds the seeds for a lexical query: its terms of document frequency at most
     * {@value #MAX_DOC_FREQUENCY_RATIO} of the documents, the {@value #MAX_TERMS} rarest at most, and always the
     * rarest term of the query, so that a query made only of frequent terms still has seeds. Terms absent from the
     * index are dropped, as they match nothing.
     *
     * <p>Only a query that is a single term or a disjunction of terms, which is what the analysis of a plain text
     * gives, is narrowed. Any other shape, which a custom analyzer may produce (phrases, synonyms), is returned
     * unchanged, as is a query none of whose terms is in the index.
     *
     * @param reader the index that holds the documents
     * @param query the lexical query, which may be {@code null} if the analyzer found no term
     * @return the query to search for seeds; {@code query} itself if it cannot or need not be narrowed
     */
    static @Nullable Query rareTerms(IndexReader reader, @Nullable Query query) throws IOException {
        Set<Term> terms = termsOf(query);
        if (terms == null) {
            return query;
        }
        List<TermFrequency> frequencies = new ArrayList<>(terms.size());
        for (Term term : terms) {
            int docFreq = reader.docFreq(term);
            if (docFreq > 0) {
                frequencies.add(new TermFrequency(term, docFreq));
            }
        }
        if (frequencies.isEmpty()) {
            return query;
        }
        frequencies.sort(Comparator.comparingInt(TermFrequency::docFreq));
        // docFreq counts documents deleted but not yet merged away, so it is compared with maxDoc, which counts them
        // too.
        long limit = (long) (MAX_DOC_FREQUENCY_RATIO * reader.maxDoc());
        List<Term> kept = new ArrayList<>(MAX_TERMS);
        for (TermFrequency frequency : frequencies) {
            if (kept.size() == MAX_TERMS || (!kept.isEmpty() && frequency.docFreq() > limit)) {
                break;
            }
            kept.add(frequency.term());
        }
        if (kept.size() == terms.size()) {
            return query;
        }
        if (kept.size() == 1) {
            return new TermQuery(kept.get(0));
        }
        BooleanQuery.Builder narrowed = new BooleanQuery.Builder();
        for (Term term : kept) {
            narrowed.add(new TermQuery(term), BooleanClause.Occur.SHOULD);
        }
        return narrowed.build();
    }

    /** Returns the distinct terms of a term or a plain disjunction of terms, or {@code null} for any other query. */
    private static @Nullable Set<Term> termsOf(@Nullable Query query) {
        if (query instanceof TermQuery term) {
            return Set.of(term.getTerm());
        }
        if (!(query instanceof BooleanQuery disjunction) || disjunction.getMinimumNumberShouldMatch() != 0) {
            return null;
        }
        Set<Term> terms = new LinkedHashSet<>();
        for (BooleanClause clause : disjunction.clauses()) {
            if (clause.occur() != BooleanClause.Occur.SHOULD || !(clause.query() instanceof TermQuery term)) {
                return null;
            }
            terms.add(term.getTerm());
        }
        return terms;
    }

    private record TermFrequency(Term term, int docFreq) {}
}
