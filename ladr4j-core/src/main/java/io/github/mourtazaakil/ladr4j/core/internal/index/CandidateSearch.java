/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.PrunedSearch;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.io.StringReader;
import java.util.Set;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.queries.mlt.MoreLikeThis;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.jspecify.annotations.Nullable;

/**
 * Finds the neighbors of the new documents of one sub-batch, one document at a time, without Lucene's HNSW index.
 *
 * <p>For a new document, the search has three steps:
 *
 * <ol>
 *   <li>The lexical seeds: the best BM25 matches, among the documents already linked, of a query made of the most
 *       characteristic terms of the document's text. When no term matches, the seeds are a deterministic spread of
 *       the linked documents instead, so that every document gets neighbors.
 *   <li>The adaptive graph exploration from the seeds, as LADR does at query time, with the document's own vector.
 *   <li>The exact join with the rest of the sub-batch: documents of one sub-batch are not linked yet, so no path of the
 *       graph leads from one to another, and each is compared to all the others.
 * </ol>
 *
 * <p>The neighbors of a document are the best candidates of the three steps, without the document itself. Not
 * thread-safe: one instance per task, as it holds a {@link VectorReader} and a {@link StoredFields}.
 */
final class CandidateSearch {

    /**
     * The number of lexical seeds. The exploration reaches the rest of the neighborhood through the graph, so a handful
     * of seeds suffices, and each costs a bulk score and an expansion.
     */
    private static final int SEED_COUNT = 10;

    /**
     * The number of terms of the lexical query: the terms of the document with the highest TF-IDF score. Enough to
     * describe the topic of a passage, few enough to keep the query selective and cheap.
     */
    private static final int MAX_QUERY_TERMS = 10;

    /** A term counts however rarely it occurs in the document: passages are short, and most terms occur once. */
    private static final int MIN_TERM_FREQUENCY = 1;

    /**
     * A term must occur in at least two documents: one that only occurs in the document itself cannot lead to any other
     * document.
     */
    private static final int MIN_DOCUMENT_FREQUENCY = 2;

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
    private final MoreLikeThis likeThis;
    private final int degree;
    private final int batchStart;
    private final int batchEnd;
    private final Query linkedOnly;

    /**
     * Opens a search for the documents of a sub-batch, for the calling thread.
     *
     * @param snapshot a snapshot that contains the sub-batch and the documents linked before it
     * @param analyzer the analyzer of the text field, the same as the corpus
     * @param batchStart the first ordinal of the sub-batch; documents with a lower ordinal are linked
     * @param batchEnd one more than the last ordinal of the sub-batch; documents with a higher ordinal are ignored
     * @throws IOException if the index cannot be read
     */
    CandidateSearch(Snapshot snapshot, Analyzer analyzer, int batchStart, int batchEnd) throws IOException {
        this.snapshot = snapshot;
        this.vectors = snapshot.vectorReader();
        this.storedFields = snapshot.reader().storedFields();
        this.likeThis = new MoreLikeThis(snapshot.reader());
        likeThis.setAnalyzer(analyzer);
        likeThis.setFieldNames(new String[] {Fields.TEXT});
        likeThis.setMaxQueryTerms(MAX_QUERY_TERMS);
        likeThis.setMinTermFreq(MIN_TERM_FREQUENCY);
        likeThis.setMinDocFreq(MIN_DOCUMENT_FREQUENCY);
        this.degree = snapshot.graph().degree();
        this.batchStart = batchStart;
        this.batchEnd = batchEnd;
        this.linkedOnly = NumericDocValuesField.newSlowRangeQuery(Fields.ORDINAL, 0, batchStart - 1);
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
        Query likeText = likeThis.like(Fields.TEXT, new StringReader(text));
        Query query = new BooleanQuery.Builder()
                .add(likeText, BooleanClause.Occur.MUST)
                .add(linkedOnly, BooleanClause.Occur.FILTER)
                .build();
        TopDocs top = PrunedSearch.topDocs(snapshot.searcher(), query, SEED_COUNT);
        boolean seeded = false;
        for (ScoreDoc hit : top.scoreDocs) {
            int seed = snapshot.ordinal(hit.doc);
            if (seed != Snapshot.ABSENT) {
                search.visit(seed);
                seeded = true;
            }
        }
        search.flush();
        return seeded;
    }

    // Evenly spaced among the linked ordinals: the same for every document of the sub-batch, and reproducible.
    private void visitSpreadSeeds(GraphSearch search) throws IOException {
        int count = Math.min(SPREAD_SEED_COUNT, batchStart);
        for (int index = 0; index < count; index++) {
            search.visit((int) ((long) index * batchStart / count));
        }
        search.flush();
    }
}
