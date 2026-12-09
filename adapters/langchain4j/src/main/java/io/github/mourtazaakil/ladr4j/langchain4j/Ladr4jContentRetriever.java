/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.langchain4j;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.Hit;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A LangChain4j {@link ContentRetriever} that answers queries with a ladr4j {@link Retriever}.
 *
 * <p>Each {@link Hit} becomes a {@link Content}:
 *
 * <ul>
 *   <li>its {@link Content#textSegment() text segment} holds the text of the document and its metadata, plus the id of
 *       the document under {@link #DOCUMENT_ID};
 *   <li>its {@link Content#metadata() content metadata} holds the score under {@link ContentMetadata#SCORE} (a {@link
 *       Double}) and the id of the document under {@link ContentMetadata#EMBEDDING_ID}, the keys that LangChain4j
 *       rerankers and aggregators read.
 * </ul>
 *
 * <p>Contents are returned most relevant first, at most {@code limit} of them. There is no minimum score: the scale of
 * a score depends on the retriever (BM25, vector similarity or rank fusion), so a threshold is meaningful only for the
 * retriever it was tuned for. Filter on {@link ContentMetadata#SCORE} downstream if you need one.
 *
 * <p>Thread-safe if the wrapped retriever is, which holds for every retriever of {@code ladr4j-core}. The retriever's
 * corpus stays owned by the caller.
 *
 * <pre>{@code
 * ContentRetriever contentRetriever = Ladr4jContentRetriever.of(AdaptiveLadrRetriever.of(corpus), 5);
 * Assistant assistant = AiServices.builder(Assistant.class)
 *     .chatModel(chatModel)
 *     .contentRetriever(contentRetriever)
 *     .build();
 * }</pre>
 */
public final class Ladr4jContentRetriever implements ContentRetriever {

    /** Key of the document id in the metadata of the {@link TextSegment}s returned. */
    public static final String DOCUMENT_ID = "document_id";

    /** The limit used by {@link #of(Retriever)}, the same as LangChain4j's embedding store retriever. */
    public static final int DEFAULT_LIMIT = 3;

    private final Retriever retriever;
    private final int limit;

    private Ladr4jContentRetriever(Retriever retriever, int limit) {
        this.retriever = retriever;
        this.limit = limit;
    }

    /**
     * Creates a content retriever that returns at most {@value #DEFAULT_LIMIT} contents per query.
     *
     * @param retriever the retriever to wrap
     * @return the content retriever
     */
    public static Ladr4jContentRetriever of(Retriever retriever) {
        return of(retriever, DEFAULT_LIMIT);
    }

    /**
     * Creates a content retriever.
     *
     * @param retriever the retriever to wrap
     * @param limit the maximum number of contents returned per query, strictly positive
     * @return the content retriever
     * @throws IllegalArgumentException if {@code limit} is not strictly positive
     */
    public static Ladr4jContentRetriever of(Retriever retriever, int limit) {
        Objects.requireNonNull(retriever, "retriever");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive, but was " + limit);
        }
        return new Ladr4jContentRetriever(retriever, limit);
    }

    /**
     * Retrieves the contents most relevant to a query.
     *
     * @param query the query; its text must not be blank
     * @return the contents, most relevant first, at most the limit of this retriever
     * @throws IllegalArgumentException if the text of the query is blank
     */
    @Override
    public List<Content> retrieve(Query query) {
        Objects.requireNonNull(query, "query");
        return retriever.retrieve(Request.of(query.text(), limit)).hits().stream()
                .map(Ladr4jContentRetriever::toContent)
                .toList();
    }

    private static Content toContent(Hit hit) {
        Document document = hit.document();
        Map<String, Object> segmentMetadata = new HashMap<>(document.metadata());
        segmentMetadata.put(DOCUMENT_ID, document.id());
        return Content.from(
                TextSegment.from(document.text(), Metadata.from(segmentMetadata)),
                Map.of(ContentMetadata.SCORE, (double) hit.score(), ContentMetadata.EMBEDDING_ID, document.id()));
    }
}
