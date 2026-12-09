/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import java.io.IOException;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.TopScoreDocCollectorManager;

/** Collects the best documents of a query with Lucene's dynamic pruning. */
public final class PrunedSearch {

    private PrunedSearch() {}

    /**
     * Collects the {@code count} best documents of a query, counting hits exactly only up to {@code count}, so that
     * Lucene can skip documents that cannot enter the top {@code count}. The total hits of the result are therefore
     * only a lower bound of the number of matching documents; the ranking is unaffected. Like
     * {@link IndexSearcher#search(Query, int)}, it never reserves room for more documents than the index holds, so a
     * huge {@code count} does not exhaust memory.
     *
     * @param searcher the searcher
     * @param query the query
     * @param count the number of documents wanted, strictly positive
     * @return the best documents, best first
     * @throws IOException if the index cannot be read
     */
    public static TopDocs topDocs(IndexSearcher searcher, Query query, int count) throws IOException {
        int hitCount = Math.max(1, Math.min(count, searcher.getIndexReader().maxDoc()));
        return searcher.search(query, new TopScoreDocCollectorManager(hitCount, hitCount));
    }
}
