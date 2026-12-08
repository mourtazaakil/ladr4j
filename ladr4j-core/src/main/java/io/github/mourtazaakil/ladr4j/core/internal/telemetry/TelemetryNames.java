/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.telemetry;

import io.opentelemetry.api.common.AttributeKey;

/** Names of the spans, metrics and attributes that ladr4j emits. Documented in {@code docs/telemetry.md}. */
public final class TelemetryNames {

    /** Instrumentation scope of every span and metric. */
    public static final String SCOPE = "io.github.mourtazaakil.ladr4j";

    /** Span of one retrieval. */
    public static final String RETRIEVE_SPAN = "ladr4j.retrieve";

    /** Histogram of the duration of retrievals, in seconds. */
    public static final String RETRIEVE_DURATION = "ladr4j.retrieve.duration";

    /** Histogram of the number of documents scored per retrieval. */
    public static final String RETRIEVE_SCORED = "ladr4j.retrieve.scored";

    /** Counter of documents added to corpora. */
    public static final String DOCUMENTS_ADDED = "ladr4j.corpus.documents.added";

    /** Counter of document deletions requested. */
    public static final String DOCUMENTS_DELETED = "ladr4j.corpus.documents.deleted";

    /** Histogram of the duration of commits, in seconds. */
    public static final String COMMIT_DURATION = "ladr4j.corpus.commit.duration";

    /** Histogram of the duration of neighbor graph insertions and rebuilds, in seconds. */
    public static final String GRAPH_DURATION = "ladr4j.corpus.graph.duration";

    /** Histogram of the duration of forced merges, in seconds. */
    public static final String MERGE_DURATION = "ladr4j.corpus.merge.duration";

    /** Name of the retriever. */
    public static final AttributeKey<String> RETRIEVER = AttributeKey.stringKey("ladr4j.retriever");

    /** Maximum number of hits requested. */
    public static final AttributeKey<Long> LIMIT = AttributeKey.longKey("ladr4j.limit");

    /** Number of hits returned. */
    public static final AttributeKey<Long> HITS = AttributeKey.longKey("ladr4j.hits");

    /** Number of BM25 seeds. */
    public static final AttributeKey<Long> SEEDS = AttributeKey.longKey("ladr4j.seeds");

    /** Number of documents scored. */
    public static final AttributeKey<Long> SCORED = AttributeKey.longKey("ladr4j.scored");

    /** Number of graph exploration rounds. */
    public static final AttributeKey<Long> ITERATIONS = AttributeKey.longKey("ladr4j.iterations");

    /** Class of the exception that ended an operation, as in the OpenTelemetry semantic conventions. */
    public static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");

    /** Unit of durations, as in the OpenTelemetry semantic conventions. */
    public static final String SECONDS = "s";

    /** Unit of counts of documents. */
    public static final String DOCUMENTS = "{document}";

    private TelemetryNames() {}
}
