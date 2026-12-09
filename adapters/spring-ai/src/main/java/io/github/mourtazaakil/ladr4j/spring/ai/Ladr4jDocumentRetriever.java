/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai;

import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.github.mourtazaakil.ladr4j.core.retrieval.Hit;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;

/**
 * A Spring AI {@link DocumentRetriever}, for components such as {@code RetrievalAugmentationAdvisor}, that answers
 * queries with a ladr4j {@link Retriever}.
 *
 * <p>Each {@link Hit} becomes a {@link Document} with the id, text and metadata of the ladr4j document and the hit's
 * score as {@link Document#getScore()}. There is no similarity threshold, as the scale of a score depends on the
 * retriever. Thread-safe if the wrapped retriever is; the corpus stays owned by the caller.
 *
 * <pre>{@code
 * RetrievalAugmentationAdvisor.builder()
 *     .documentRetriever(Ladr4jDocumentRetriever.of(AdaptiveLadrRetriever.of(corpus), 5))
 *     .build();
 * }</pre>
 */
public final class Ladr4jDocumentRetriever implements DocumentRetriever {

    /** The limit used by {@link #of(Retriever)}, the same as the default top-k of Spring AI's vector store retriever. */
    public static final int DEFAULT_LIMIT = 4;

    private final Retriever retriever;
    private final int limit;

    private Ladr4jDocumentRetriever(Retriever retriever, int limit) {
        this.retriever = retriever;
        this.limit = limit;
    }

    /**
     * Creates a document retriever that returns at most {@value #DEFAULT_LIMIT} documents per query.
     *
     * @param retriever the retriever to wrap
     * @return the document retriever
     */
    public static Ladr4jDocumentRetriever of(Retriever retriever) {
        return of(retriever, DEFAULT_LIMIT);
    }

    /**
     * Creates a document retriever.
     *
     * @param retriever the retriever to wrap
     * @param limit the maximum number of documents returned per query, positive
     * @return the document retriever
     */
    public static Ladr4jDocumentRetriever of(Retriever retriever, int limit) {
        Objects.requireNonNull(retriever, "retriever");
        Arguments.requirePositive(limit, "limit");
        return new Ladr4jDocumentRetriever(retriever, limit);
    }

    /**
     * Retrieves the documents most relevant to a query, most relevant first.
     *
     * @param query the query, with a text that is not blank
     * @return at most the limit of this retriever's documents
     */
    @Override
    public List<Document> retrieve(Query query) {
        Objects.requireNonNull(query, "query");
        return retriever.retrieve(Request.of(query.text(), limit)).hits().stream()
                .map(Ladr4jDocumentRetriever::toDocument)
                .toList();
    }

    private static Document toDocument(Hit hit) {
        var document = hit.document();
        Map<String, Object> metadata = Map.copyOf(document.metadata());
        return Document.builder()
                .id(document.id())
                .text(document.text())
                .metadata(metadata)
                .score((double) hit.score())
                .build();
    }
}
