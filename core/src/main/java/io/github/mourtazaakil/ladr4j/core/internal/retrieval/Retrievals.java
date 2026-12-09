/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import io.github.mourtazaakil.ladr4j.core.internal.index.Snapshot;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.FilterQueries;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.PrunedSearch;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import io.github.mourtazaakil.ladr4j.core.retrieval.Hit;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.apache.lucene.search.TotalHits;
import org.apache.lucene.search.Weight;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.util.QueryBuilder;
import org.jspecify.annotations.Nullable;

/** Operations shared by the retrievers. */
public final class Retrievals {

    private static final TopDocs NO_DOCS = new TopDocs(new TotalHits(0, TotalHits.Relation.EQUAL_TO), new ScoreDoc[0]);

    private Retrievals() {}

    /**
     * Checks that the corpus maintains a vector index, for a retriever that cannot work without it.
     *
     * @param corpus the corpus
     * @param index the index the retriever needs
     * @param retriever the name of the retriever, for the message
     * @throws IllegalArgumentException if the corpus does not maintain the index
     */
    public static void requireVectorIndex(Corpus corpus, VectorIndex index, String retriever) {
        if (!corpus.config().vectorIndexes().contains(index)) {
            throw new IllegalArgumentException(retriever + " needs the " + index + " vector index, but the corpus has "
                    + corpus.config().vectorIndexes() + ": enable it in Corpus.Config.withVectorIndexes");
        }
    }

    /**
     * Encodes a query, checking what the encoder returns like the corpus does for passages.
     *
     * @param config the configuration of the corpus, for its encoder
     * @param text the text of the query
     * @return the vector of the query
     * @throws IllegalStateException if the encoder returns a vector of the wrong dimension
     */
    public static float[] encodeQuery(Corpus.Config config, String text) {
        float[] vector = config.encoder().encodeQuery(text);
        if (vector.length != config.encoder().dimension()) {
            throw new IllegalStateException("the encoder returned dimension " + vector.length + ", not "
                    + config.encoder().dimension());
        }
        return vector;
    }

    /**
     * Bounds the number of results a top-scores collector reserves, so that a huge request limit costs nothing.
     *
     * @param snapshot the snapshot to search
     * @param wanted the number of results wanted
     * @return {@code wanted}, capped at the number of documents of the snapshot, and at least one
     */
    public static int capacity(Snapshot snapshot, int wanted) {
        return Math.max(1, Math.min(wanted, snapshot.reader().maxDoc()));
    }

    /**
     * Returns the time elapsed since {@code startNanos}, a value of {@link System#nanoTime()}.
     *
     * @param startNanos the start
     * @return the elapsed time
     */
    public static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    /**
     * Returns the time between two values of {@link System#nanoTime()}.
     *
     * @param startNanos the start
     * @param endNanos the end
     * @return the duration
     */
    public static Duration between(long startNanos, long endNanos) {
        return Duration.ofNanos(endNanos - startNanos);
    }

    /**
     * Returns the BM25 query for a text, or {@code null} if the analyzer finds no term in it.
     *
     * @param config the configuration of the corpus, for its analyzer
     * @param text the text to search
     * @return the query, or {@code null}
     */
    public static @Nullable Query lexicalQuery(Corpus.Config config, String text) {
        return new QueryBuilder(config.analyzer()).createBooleanQuery(Fields.TEXT, text);
    }

    /**
     * Returns the Lucene query of the filter of a request, or {@code null} if the request has no filter.
     *
     * @param request the request
     * @return the query, or {@code null}
     */
    public static @Nullable Query filterQuery(Request request) {
        Filter filter = request.filter();
        return filter == null ? null : FilterQueries.toQuery(filter);
    }

    /**
     * Returns the best documents for a BM25 query among those a filter accepts; none if the query is {@code null}.
     * Collection stops counting hits once {@code count} documents matched, so that Lucene's dynamic pruning can skip
     * documents that cannot enter the top {@code count}. The total hits of the result are therefore only a lower bound
     * of the number of matching documents; the ranking is unaffected.
     *
     * @param snapshot the snapshot to search
     * @param query the BM25 query, or {@code null}
     * @param filter the filter, or {@code null} to accept every document
     * @param count the number of documents wanted
     * @return the best documents
     * @throws IOException if the index cannot be read
     */
    public static TopDocs bm25(Snapshot snapshot, @Nullable Query query, @Nullable Query filter, int count)
            throws IOException {
        if (query == null) {
            return NO_DOCS;
        }
        if (filter == null) {
            return PrunedSearch.topDocs(snapshot.searcher(), query, count);
        }
        Query filtered = new BooleanQuery.Builder()
                .add(query, BooleanClause.Occur.MUST)
                .add(filter, BooleanClause.Occur.FILTER)
                .build();
        return PrunedSearch.topDocs(snapshot.searcher(), filtered, count);
    }

    /**
     * Returns the best documents according to Lucene's HNSW index, among those a filter accepts. The total hits of the
     * result are the number of vectors compared to the query vector, summed over the segments, not the number of
     * results: {@code count} for an index with enough documents.
     *
     * @param snapshot the snapshot to search
     * @param vector the query vector
     * @param filter the filter, or {@code null} to accept every document
     * @param count the number of documents wanted
     * @return the best documents
     * @throws IOException if the index cannot be read
     */
    public static TopDocs hnsw(Snapshot snapshot, float[] vector, @Nullable Query filter, int count)
            throws IOException {
        var query = new VisitedCountingKnnQuery(vector, count, filter);
        TopDocs top = snapshot.searcher().search(query, count);
        return new TopDocs(new TotalHits(query.visited, TotalHits.Relation.EQUAL_TO), top.scoreDocs);
    }

    /**
     * A kNN query that records how many vectors the search compared to the query vector. Lucene rewrites the query to
     * its final hits, so the per-segment counts, which it keeps in the total hits of each segment's result, are only
     * visible while it merges them. A segment's count is the number of vectors its graph search visited, or the number
     * of documents the filter accepted when the segment was searched exhaustively. The instance is single-use: create
     * one per search.
     */
    private static final class VisitedCountingKnnQuery extends KnnFloatVectorQuery {

        private long visited;

        VisitedCountingKnnQuery(float[] vector, int count, @Nullable Query filter) {
            super(Fields.VECTOR, vector, count, filter);
        }

        /**
         * Sums the vectors compared per segment. Lucene may merge twice, the second time after exploring again the
         * segments that may still hold better hits; the last merge holds the latest count of every segment.
         */
        @Override
        protected TopDocs mergeLeafResults(TopDocs[] perLeafResults) {
            long sum = 0;
            for (TopDocs perLeaf : perLeafResults) {
                sum += perLeaf.totalHits.value();
            }
            visited = sum;
            return super.mergeLeafResults(perLeafResults);
        }
    }

    /**
     * Returns the live documents a filter accepts, by Lucene document id, or {@code null} if the filter is {@code null}
     * and every document is accepted. Costs one pass over the matching documents.
     *
     * @param snapshot the snapshot to search
     * @param filter the filter, or {@code null}
     * @return the accepted documents, or {@code null}
     * @throws IOException if the index cannot be read
     */
    public static @Nullable FixedBitSet accepted(Snapshot snapshot, @Nullable Query filter) throws IOException {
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

    /**
     * Loads the documents of Lucene hits, best first.
     *
     * @param snapshot the snapshot
     * @param scoreDocs the hits
     * @param limit the maximum number of hits
     * @return the hits
     * @throws IOException if the documents cannot be read
     */
    public static List<Hit> hits(Snapshot snapshot, ScoreDoc[] scoreDocs, int limit) throws IOException {
        int count = Math.min(limit, scoreDocs.length);
        int[] docs = new int[count];
        float[] scores = new float[count];
        for (int rank = 0; rank < count; rank++) {
            docs[rank] = scoreDocs[rank].doc;
            scores[rank] = scoreDocs[rank].score;
        }
        return hits(snapshot, docs, scores, count);
    }

    /**
     * Loads the documents of a ranking of Lucene document ids, best first.
     *
     * @param snapshot the snapshot
     * @param ranking the ranking
     * @param limit the maximum number of hits
     * @return the hits
     * @throws IOException if the documents cannot be read
     */
    public static List<Hit> hitsOfDocs(Snapshot snapshot, TopScores.Ranking ranking, int limit) throws IOException {
        int count = Math.min(limit, ranking.ids().length);
        return hits(snapshot, Arrays.copyOf(ranking.ids(), count), ranking.scores(), count);
    }

    /**
     * Loads the documents of a ranking of ordinals, best first. Ordinals of deleted documents are skipped.
     *
     * @param snapshot the snapshot
     * @param ranking the ranking
     * @param limit the maximum number of hits
     * @return the hits
     * @throws IOException if the documents cannot be read
     */
    public static List<Hit> hitsOfOrdinals(Snapshot snapshot, TopScores.Ranking ranking, int limit) throws IOException {
        int capacity = Math.min(limit, ranking.ids().length);
        int[] docs = new int[capacity];
        float[] scores = new float[capacity];
        int count = 0;
        for (int rank = 0; rank < ranking.ids().length && count < capacity; rank++) {
            int doc = snapshot.doc(ranking.ids()[rank]);
            if (doc != Snapshot.ABSENT) {
                docs[count] = doc;
                scores[count] = ranking.scores()[rank];
                count++;
            }
        }
        return hits(snapshot, Arrays.copyOf(docs, count), scores, count);
    }

    /** Pairs the first {@code count} documents, loaded together, with their scores. */
    private static List<Hit> hits(Snapshot snapshot, int[] docs, float[] scores, int count) throws IOException {
        Document[] documents = snapshot.documents(docs);
        List<Hit> hits = new ArrayList<>(count);
        for (int rank = 0; rank < count; rank++) {
            hits.add(new Hit(documents[rank], scores[rank]));
        }
        return hits;
    }
}
