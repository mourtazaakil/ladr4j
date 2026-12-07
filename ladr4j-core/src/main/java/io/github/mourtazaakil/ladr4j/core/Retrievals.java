/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.FilterQueries;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.Scorer;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.Weight;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.util.QueryBuilder;
import org.jspecify.annotations.Nullable;

/** Operations shared by the retrievers. */
final class Retrievals {

    private static final TopDocs NO_DOCS = new TopDocs(
            new org.apache.lucene.search.TotalHits(0, org.apache.lucene.search.TotalHits.Relation.EQUAL_TO),
            new ScoreDoc[0]);

    private Retrievals() {}

    /** Returns the time elapsed since {@code startNanos}, a value of {@link System#nanoTime()}. */
    static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    /** Returns the BM25 query for a text, or {@code null} if the analyzer finds no term in it. */
    static @Nullable Query lexicalQuery(Corpus corpus, String text) {
        return new QueryBuilder(corpus.config().analyzer()).createBooleanQuery(Fields.TEXT, text);
    }

    /** Returns the Lucene query of the filter of a request, or {@code null} if the request has no filter. */
    static @Nullable Query filterQuery(Request request) {
        Filter filter = request.filter();
        return filter == null ? null : FilterQueries.toQuery(filter);
    }

    /**
     * Returns the best documents for a BM25 query among those a filter accepts; none if the query is {@code null}.
     */
    static TopDocs bm25(Snapshot snapshot, @Nullable Query query, @Nullable Query filter, int count)
            throws IOException {
        if (query == null) {
            return NO_DOCS;
        }
        if (filter == null) {
            return snapshot.searcher().search(query, count);
        }
        Query filtered = new BooleanQuery.Builder()
                .add(query, BooleanClause.Occur.MUST)
                .add(filter, BooleanClause.Occur.FILTER)
                .build();
        return snapshot.searcher().search(filtered, count);
    }

    /** Returns the best documents according to Lucene's HNSW index, among those a filter accepts. */
    static TopDocs hnsw(Snapshot snapshot, float[] vector, @Nullable Query filter, int count) throws IOException {
        return snapshot.searcher().search(new KnnFloatVectorQuery(Fields.VECTOR, vector, count, filter), count);
    }

    /**
     * Returns the live documents a filter accepts, by Lucene document id, or {@code null} if the filter is {@code null}
     * and every document is accepted. Costs one pass over the matching documents.
     */
    static @Nullable FixedBitSet accepted(Snapshot snapshot, @Nullable Query filter) throws IOException {
        if (filter == null) {
            return null;
        }
        IndexSearcher searcher = snapshot.searcher();
        Weight weight = searcher.createWeight(searcher.rewrite(filter), ScoreMode.COMPLETE_NO_SCORES, 1);
        FixedBitSet accepted = new FixedBitSet(Math.max(1, snapshot.reader().maxDoc()));
        for (LeafReaderContext leaf : snapshot.reader().leaves()) {
            Scorer scorer = weight.scorer(leaf);
            if (scorer == null) {
                continue;
            }
            Bits liveDocs = leaf.reader().getLiveDocs();
            DocIdSetIterator docs = scorer.iterator();
            for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
                if (liveDocs == null || liveDocs.get(doc)) {
                    accepted.set(leaf.docBase + doc);
                }
            }
        }
        return accepted;
    }

    /** Loads the documents of Lucene hits, best first. */
    static List<Hit> hits(Snapshot snapshot, ScoreDoc[] scoreDocs, int limit) throws IOException {
        int count = Math.min(limit, scoreDocs.length);
        List<Hit> hits = new ArrayList<>(count);
        for (int rank = 0; rank < count; rank++) {
            hits.add(new Hit(snapshot.document(scoreDocs[rank].doc), scoreDocs[rank].score));
        }
        return hits;
    }

    /** Loads the documents of a ranking of Lucene document ids, best first. */
    static List<Hit> hitsOfDocs(Snapshot snapshot, TopScores.Ranking ranking, int limit) throws IOException {
        int count = Math.min(limit, ranking.ids().length);
        List<Hit> hits = new ArrayList<>(count);
        for (int rank = 0; rank < count; rank++) {
            hits.add(new Hit(snapshot.document(ranking.ids()[rank]), ranking.scores()[rank]));
        }
        return hits;
    }

    /** Loads the documents of a ranking of ordinals, best first. Ordinals of deleted documents are skipped. */
    static List<Hit> hitsOfOrdinals(Snapshot snapshot, TopScores.Ranking ranking, int limit) throws IOException {
        List<Hit> hits = new ArrayList<>(Math.min(limit, ranking.ids().length));
        for (int rank = 0; rank < ranking.ids().length && hits.size() < limit; rank++) {
            int doc = snapshot.doc(ranking.ids()[rank]);
            if (doc != Snapshot.ABSENT) {
                hits.add(new Hit(snapshot.document(doc), ranking.scores()[rank]));
            }
        }
        return hits;
    }
}
