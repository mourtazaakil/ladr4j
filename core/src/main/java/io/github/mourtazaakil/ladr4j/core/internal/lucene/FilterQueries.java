/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;

/** Translates {@link Filter}s into Lucene queries on the metadata fields. */
public final class FilterQueries {

    private FilterQueries() {}

    /**
     * Returns the query that matches the documents a filter accepts.
     *
     * @param filter the filter
     * @return the query, to be used as a non-scoring clause
     */
    public static Query toQuery(Filter filter) {
        return switch (filter) {
            case Filter.Equal(String key, String value) -> new TermQuery(new Term(Fields.metadata(key), value));
            case Filter.AnyOf(String key, var values) ->
                new TermInSetQuery(
                        Fields.metadata(key), values.stream().map(BytesRef::new).toList());
            case Filter.AllOf(var filters) -> {
                var all = new BooleanQuery.Builder();
                filters.forEach(each -> all.add(toQuery(each), BooleanClause.Occur.FILTER));
                yield all.build();
            }
        };
    }
}
