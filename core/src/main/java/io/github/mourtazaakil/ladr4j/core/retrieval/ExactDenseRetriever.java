/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusStore;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.retrieval.Retrievals;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.VectorScorer;
import org.apache.lucene.util.Bits;
import org.jspecify.annotations.Nullable;

/**
 * Retrieves documents by comparing the query vector to the vector of every document.
 *
 * <p>The exact result of dense retrieval, at a cost linear in the size of the corpus: the reference that approximate
 * retrievers are measured against. Scores are vector similarities.
 */
public final class ExactDenseRetriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "dense-exact";

    private final CorpusStore store;

    private ExactDenseRetriever(CorpusStore store) {
        this.store = store;
    }

    /**
     * Creates a retriever.
     *
     * @param corpus the corpus to search
     * @return the retriever
     */
    public static ExactDenseRetriever of(Corpus corpus) {
        return new ExactDenseRetriever(CorpusAccess.store(Objects.requireNonNull(corpus, "corpus")));
    }

    @Override
    public Response retrieve(Request request) {
        Objects.requireNonNull(request, "request");
        return store.telemetry().retrieve(NAME, request, () -> search(request));
    }

    private Response search(Request request) {
        long start = System.nanoTime();
        float[] queryVector = Retrievals.encodeQuery(store.config(), request.query());
        Query filter = Retrievals.filterQuery(request);
        return store.read(snapshot -> {
            Bits accepted = Retrievals.accepted(snapshot, filter);
            TopScores best = new TopScores(Retrievals.capacity(snapshot, request.limit()));
            int scored = 0;
            for (LeafReaderContext leaf : snapshot.reader().leaves()) {
                scored += scoreLeaf(leaf, queryVector, accepted, best);
            }
            TopScores.Ranking ranking = best.drain();
            long searched = System.nanoTime();
            List<Hit> hits = Retrievals.hitsOfDocs(snapshot, ranking, request.limit());
            return new Response(
                    hits,
                    new Response.Statistics(
                            0, scored, 0, Retrievals.since(start), Retrievals.between(start, searched)));
        });
    }

    // Scores the live documents of a segment that the filter accepts; every live document if accepted is null.
    private static int scoreLeaf(LeafReaderContext leaf, float[] queryVector, @Nullable Bits accepted, TopScores best)
            throws IOException {
        FloatVectorValues values = leaf.reader().getFloatVectorValues(Fields.VECTOR);
        if (values == null) {
            return 0;
        }
        VectorScorer scorer = values.scorer(queryVector);
        if (scorer == null) {
            return 0;
        }
        Bits liveDocs = leaf.reader().getLiveDocs();
        DocIdSetIterator docs = scorer.iterator();
        int scored = 0;
        for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
            boolean live = liveDocs == null || liveDocs.get(doc);
            if (live && (accepted == null || accepted.get(leaf.docBase + doc))) {
                best.offer(leaf.docBase + doc, scorer.score());
                scored++;
            }
        }
        return scored;
    }
}
