/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.PostingsEnum;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.util.Bits;
import org.jspecify.annotations.Nullable;

/**
 * Finds the neighbors of the new documents of one sub-batch, one document at a time, without Lucene's HNSW index.
 *
 * <p>For a new document, the search has three steps:
 *
 * <ol>
 *   <li>The lexical seeds: documents already linked that share one of the rarest terms of the document's text, found
 *       by walking the postings of those terms, without scoring. When no term leads to a linked document, the seeds
 *       are a deterministic spread of the linked documents instead, so that every document gets neighbors.
 *   <li>The adaptive graph exploration from the seeds, as LADR does at query time, with the document's own vector.
 *   <li>The exact join with the rest of the sub-batch: documents of one sub-batch are not linked yet, so no path of the
 *       graph leads from one to another, and each is compared to all the others.
 * </ol>
 *
 * <p>Why the lexical seeds need no ranking: they only have to land in the right region of the vector space, and the
 * exploration of step 2, which scores every candidate with the document's own vector, does the ranking. Any linked
 * document that shares a rare term with the new one is a good enough starting point, because a rare term is
 * topical: few documents have it, and they are about the same thing. Scoring the matches (BM25, or a
 * more-like-this query, which also pays to select its terms) found seeds that were no better for the quality of the
 * graph, and made the indexing of a corpus markedly slower. The measured quality of the graph was the same; see
 * {@code docs/architecture.md}.
 *
 * <p>The known bias: postings list documents in index order, so a term that occurs in more documents than are read
 * yields the oldest linked documents first, not the most similar ones. The rarest terms are tried first, and a term is
 * read only up to {@value #MAX_POSTINGS_PER_TERM} postings, so the bias only matters for terms that are not rare; the
 * exploration and the later offers from newer documents compensate for it.
 *
 * <p>The neighbors of a document are the best candidates of the three steps, without the document itself. Not
 * thread-safe: one instance per task, as it holds a {@link VectorReader} and a {@link StoredFields}.
 */
final class CandidateSearch {

    /**
     * The number of lexical seeds. The exploration reaches the rest of the neighborhood through the graph, so a handful
     * of seeds suffices, and each costs an expansion.
     */
    private static final int SEED_COUNT = 10;

    /**
     * The number of terms whose postings are walked: the rarest terms of the document. Enough to describe the topic of
     * a passage and to still find seeds when the rarest terms lead to no linked document, few enough to keep the walk
     * short.
     */
    private static final int MAX_SEED_TERMS = 10;

    /**
     * A term must occur in at least two documents: one that only occurs in the document itself cannot lead to any other
     * document.
     */
    private static final int MIN_DOCUMENT_FREQUENCY = 2;

    /**
     * The most postings read per term. Lucene encodes postings in blocks of 128 documents, so this is four blocks: a
     * term that occurs in up to that many documents is read in full, and the cost of a frequent term stays bounded
     * instead of growing with the corpus. It is also ample: {@link #SEED_COUNT} seeds are needed, and the terms read
     * first are the rarest, so most of their postings are linked documents.
     */
    private static final int MAX_POSTINGS_PER_TERM = 512;

    /**
     * The number of already-linked documents that seed the exploration of a document with no lexical seed, evenly spread
     * over the corpus so that they land in different regions of the vector space.
     */
    private static final int SPREAD_SEED_COUNT = 16;

    /**
     * The maximum number of exploration rounds. Linking a document needs its immediate surroundings only, not the
     * convergence a query may want, and the same bound keeps adaptive LADR's latency in check.
     */
    private static final int MAX_EXPLORATION_ROUNDS = 16;

    private static final Set<String> TEXT_ONLY = Set.of(Fields.TEXT);

    private final Snapshot snapshot;
    private final VectorReader vectors;
    private final StoredFields storedFields;
    private final Analyzer analyzer;
    private final DocFreqCache frequencies;
    private final int degree;
    private final int batchStart;
    private final int batchEnd;

    /**
     * Opens a search for the documents of a sub-batch, for the calling thread.
     *
     * @param snapshot a snapshot that contains the sub-batch and the documents linked before it
     * @param analyzer the analyzer of the text field, the same as the corpus
     * @param frequencies the document frequencies of the snapshot, which tasks share
     * @param batchStart the first ordinal of the sub-batch; documents with a lower ordinal are linked
     * @param batchEnd one more than the last ordinal of the sub-batch; documents with a higher ordinal are ignored
     * @throws IOException if the index cannot be read
     */
    CandidateSearch(Snapshot snapshot, Analyzer analyzer, DocFreqCache frequencies, int batchStart, int batchEnd)
            throws IOException {
        this.snapshot = snapshot;
        this.vectors = snapshot.vectorReader();
        this.storedFields = snapshot.reader().storedFields();
        this.analyzer = analyzer;
        this.frequencies = frequencies;
        this.degree = snapshot.graph().degree();
        this.batchStart = batchStart;
        this.batchEnd = batchEnd;
    }

    /**
     * Finds the neighbors of a document.
     *
     * @param ordinal the ordinal of a document of the sub-batch
     * @return its neighbors, closest first, at most the degree of the graph, with their similarity to the document; or
     *     {@code null} if the document is not live: it was deleted, or replaced by a later one
     * @throws IOException if the index cannot be read
     */
    TopScores.@Nullable Ranking neighbors(int ordinal) throws IOException {
        float[] vector = vectors.copy(ordinal);
        if (vector == null) {
            return null;
        }
        GraphSearch search = GraphSearch.of(snapshot, vectors, vector, null, batchEnd, degree);
        search.exclude(ordinal);
        if (batchStart > 0) {
            if (!visitLexicalSeeds(search, ordinal)) {
                visitSpreadSeeds(search);
            }
            search.expand(degree, MAX_EXPLORATION_ROUNDS);
        }
        for (int other = batchStart; other < batchEnd; other++) {
            search.visit(other);
        }
        search.flush();
        return search.best().drain();
    }

    // Returns whether at least one seed was visited.
    private boolean visitLexicalSeeds(GraphSearch search, int ordinal) throws IOException {
        Document stored = storedFields.document(snapshot.doc(ordinal), TEXT_ONLY);
        String text = stored.get(Fields.TEXT);
        if (text == null) {
            return false;
        }
        int found = 0;
        for (Term term : rarestTerms(text)) {
            found += visitPostings(search, term, SEED_COUNT - found);
            if (found == SEED_COUNT) {
                break;
            }
        }
        search.flush();
        return found > 0;
    }

    // Visits up to the wanted number of linked, live documents of the postings of a term, reading at most
    // MAX_POSTINGS_PER_TERM postings. Returns how many it visited.
    private int visitPostings(GraphSearch search, Term term, int wanted) throws IOException {
        int read = 0;
        int found = 0;
        for (LeafReaderContext leaf : snapshot.reader().leaves()) {
            LeafReader segment = leaf.reader();
            PostingsEnum postings = segment.postings(term, PostingsEnum.NONE);
            if (postings == null) {
                continue;
            }
            Bits live = segment.getLiveDocs();
            for (int doc = postings.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = postings.nextDoc()) {
                read++;
                if (live == null || live.get(doc)) {
                    int seed = snapshot.ordinal(leaf.docBase + doc);
                    if (seed != Snapshot.ABSENT && seed < batchStart && search.visit(seed)) {
                        found++;
                    }
                }
                if (found == wanted || read == MAX_POSTINGS_PER_TERM) {
                    return found;
                }
            }
        }
        return found;
    }

    // The distinct terms of the text with a document frequency of at least MIN_DOCUMENT_FREQUENCY, the rarest
    // MAX_SEED_TERMS of them, rarest first. Ties keep the order of the text, so the result is deterministic.
    private List<Term> rarestTerms(String text) throws IOException {
        Set<String> distinct = new LinkedHashSet<>();
        try (TokenStream stream = analyzer.tokenStream(Fields.TEXT, text)) {
            CharTermAttribute term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                distinct.add(term.toString());
            }
            stream.end();
        }
        record Candidate(String word, int frequency) {}
        List<Candidate> candidates = new ArrayList<>(distinct.size());
        for (String word : distinct) {
            int frequency = frequencies.of(word);
            if (frequency >= MIN_DOCUMENT_FREQUENCY) {
                candidates.add(new Candidate(word, frequency));
            }
        }
        candidates.sort(Comparator.comparingInt(Candidate::frequency));
        List<Term> rarest = new ArrayList<>(MAX_SEED_TERMS);
        for (Candidate candidate : candidates.subList(0, Math.min(MAX_SEED_TERMS, candidates.size()))) {
            rarest.add(new Term(Fields.TEXT, candidate.word()));
        }
        return rarest;
    }

    // The same linked documents for every document of the sub-batch, and reproducible.
    private void visitSpreadSeeds(GraphSearch search) throws IOException {
        search.visitSpread(SPREAD_SEED_COUNT, batchStart);
    }
}
