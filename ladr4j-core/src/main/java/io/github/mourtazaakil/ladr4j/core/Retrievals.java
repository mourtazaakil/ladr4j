/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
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

    /** Returns the best documents for a BM25 query; none if the query is {@code null}. */
    static TopDocs bm25(Snapshot snapshot, @Nullable Query query, int count) throws IOException {
        return query == null ? NO_DOCS : snapshot.searcher().search(query, count);
    }

    /** Returns the best documents according to Lucene's HNSW index. */
    static TopDocs hnsw(Snapshot snapshot, float[] vector, int count) throws IOException {
        return snapshot.searcher().search(new KnnFloatVectorQuery(Fields.VECTOR, vector, count), count);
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
