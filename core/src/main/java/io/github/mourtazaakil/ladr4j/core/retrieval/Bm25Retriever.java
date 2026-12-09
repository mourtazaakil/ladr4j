/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.retrieval;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusStore;
import io.github.mourtazaakil.ladr4j.core.internal.retrieval.Retrievals;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;

/**
 * Retrieves documents by lexical matching with BM25, without vectors.
 *
 * <p>Fast and strong on queries that share words with the relevant documents; blind to synonyms and paraphrases. Scores
 * are BM25 scores.
 */
public final class Bm25Retriever implements Retriever {

    /** Name of this retriever in telemetry. */
    private static final String NAME = "bm25";

    private final Corpus corpus;
    private final CorpusStore store;

    private Bm25Retriever(Corpus corpus) {
        this.corpus = corpus;
        this.store = CorpusAccess.store(corpus);
    }

    /**
     * Creates a retriever.
     *
     * @param corpus the corpus to search
     * @return the retriever
     */
    public static Bm25Retriever of(Corpus corpus) {
        return new Bm25Retriever(Objects.requireNonNull(corpus, "corpus"));
    }

    @Override
    public Response retrieve(Request request) {
        Objects.requireNonNull(request, "request");
        return store.telemetry().retrieve(NAME, request, () -> search(request));
    }

    private Response search(Request request) {
        long start = System.nanoTime();
        Query query = Retrievals.lexicalQuery(corpus, request.query());
        return store.read(snapshot -> {
            ScoreDoc[] top =
                    Retrievals.bm25(snapshot, query, Retrievals.filterQuery(request), request.limit()).scoreDocs;
            long searched = System.nanoTime();
            List<Hit> hits = Retrievals.hits(snapshot, top, request.limit());
            return new Response(
                    hits,
                    new Response.Statistics(0, 0, 0, Retrievals.since(start), Retrievals.between(start, searched)));
        });
    }
}
