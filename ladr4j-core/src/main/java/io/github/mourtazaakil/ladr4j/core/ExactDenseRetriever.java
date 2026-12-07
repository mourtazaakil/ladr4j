/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.util.TopScores;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.VectorScorer;
import org.apache.lucene.util.Bits;

/**
 * Retrieves documents by comparing the query vector to the vector of every document.
 *
 * <p>The exact result of dense retrieval, at a cost linear in the size of the corpus: the reference that approximate
 * retrievers are measured against. Scores are vector similarities.
 */
public final class ExactDenseRetriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "dense-exact";

    private final Corpus corpus;

    private ExactDenseRetriever(Corpus corpus) {
        this.corpus = corpus;
    }

    /**
     * Creates a retriever.
     *
     * @param corpus the corpus to search
     * @return the retriever
     */
    public static ExactDenseRetriever of(Corpus corpus) {
        return new ExactDenseRetriever(Objects.requireNonNull(corpus, "corpus"));
    }

    @Override
    public Response retrieve(Request request) {
        Objects.requireNonNull(request, "request");
        return corpus.telemetry().retrieve(NAME, request, () -> search(request));
    }

    private Response search(Request request) {
        long start = System.nanoTime();
        float[] queryVector = corpus.config().encoder().encodeQuery(request.query());
        return corpus.read(snapshot -> {
            TopScores best = new TopScores(request.limit());
            int scored = 0;
            for (LeafReaderContext leaf : snapshot.reader().leaves()) {
                scored += scoreLeaf(leaf, queryVector, best);
            }
            List<Hit> hits = Retrievals.hitsOfDocs(snapshot, best.drain(), request.limit());
            return new Response(hits, new Response.Statistics(0, scored, 0, Retrievals.since(start)));
        });
    }

    private static int scoreLeaf(LeafReaderContext leaf, float[] queryVector, TopScores best) throws IOException {
        FloatVectorValues values = leaf.reader().getFloatVectorValues(Fields.VECTOR);
        if (values == null) {
            return 0;
        }
        VectorScorer scorer = values.scorer(queryVector);
        Bits liveDocs = leaf.reader().getLiveDocs();
        DocIdSetIterator docs = scorer.iterator();
        int scored = 0;
        for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
            if (liveDocs == null || liveDocs.get(doc)) {
                best.offer(leaf.docBase + doc, scorer.score());
                scored++;
            }
        }
        return scored;
    }
}
