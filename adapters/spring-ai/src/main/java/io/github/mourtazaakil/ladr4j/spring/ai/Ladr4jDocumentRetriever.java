/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.spring.ai;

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
 * A Spring AI {@link DocumentRetriever} that answers queries with a ladr4j {@link Retriever}, for the modular RAG
 * components of Spring AI such as {@code RetrievalAugmentationAdvisor}.
 *
 * <p>Each {@link Hit} becomes a Spring AI {@link Document} with the id, the text and the metadata of the ladr4j
 * document, and the score of the hit as {@link Document#getScore()}. Documents are returned most relevant first, at most
 * {@code limit} of them. There is no similarity threshold: the scale of a score depends on the retriever (BM25, vector
 * similarity or rank fusion), so a threshold is meaningful only for the retriever it was tuned for.
 *
 * <p>Thread-safe if the wrapped retriever is, which holds for every retriever of {@code ladr4j-core}. The retriever's
 * corpus stays owned by the caller.
 *
 * <pre>{@code
 * DocumentRetriever documentRetriever = Ladr4jDocumentRetriever.of(AdaptiveLadrRetriever.of(corpus), 5);
 * Advisor advisor = RetrievalAugmentationAdvisor.builder().documentRetriever(documentRetriever).build();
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
     * @param limit the maximum number of documents returned per query, strictly positive
     * @return the document retriever
     * @throws IllegalArgumentException if {@code limit} is not strictly positive
     */
    public static Ladr4jDocumentRetriever of(Retriever retriever, int limit) {
        Objects.requireNonNull(retriever, "retriever");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive, but was " + limit);
        }
        return new Ladr4jDocumentRetriever(retriever, limit);
    }

    /**
     * Retrieves the documents most relevant to a query.
     *
     * @param query the query; its text must not be blank
     * @return the documents, most relevant first, at most the limit of this retriever
     * @throws IllegalArgumentException if the text of the query is blank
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
