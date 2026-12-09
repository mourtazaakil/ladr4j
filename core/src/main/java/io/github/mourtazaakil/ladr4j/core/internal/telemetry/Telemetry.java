/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.telemetry;

import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Response;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.LongHistogram;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Emits the spans and metrics of a corpus and of its retrievers.
 *
 * <p>Built on the OpenTelemetry API only: without an OpenTelemetry SDK, every call is a no-op. Thread-safe.
 */
public final class Telemetry {

    private static final double NANOS_PER_SECOND = 1e9;

    private final Tracer tracer;
    private final DoubleHistogram retrieveDuration;
    private final LongHistogram retrieveScored;
    private final LongCounter documentsAdded;
    private final LongCounter documentsDeleted;
    private final DoubleHistogram commitDuration;
    private final DoubleHistogram graphDuration;
    private final DoubleHistogram mergeDuration;

    private Telemetry(OpenTelemetry openTelemetry) {
        this.tracer = openTelemetry.getTracer(TelemetryNames.SCOPE);
        Meter meter = openTelemetry.getMeter(TelemetryNames.SCOPE);
        this.retrieveDuration = meter.histogramBuilder(TelemetryNames.RETRIEVE_DURATION)
                .setDescription("Duration of retrievals, including query encoding.")
                .setUnit(TelemetryNames.SECONDS)
                .build();
        this.retrieveScored = meter.histogramBuilder(TelemetryNames.RETRIEVE_SCORED)
                .setDescription("Number of documents whose vector was compared to the query vector, per retrieval.")
                .setUnit(TelemetryNames.DOCUMENTS)
                .ofLongs()
                .build();
        this.documentsAdded = meter.counterBuilder(TelemetryNames.DOCUMENTS_ADDED)
                .setDescription("Number of documents added or replaced.")
                .setUnit(TelemetryNames.DOCUMENTS)
                .build();
        this.documentsDeleted = meter.counterBuilder(TelemetryNames.DOCUMENTS_DELETED)
                .setDescription("Number of document deletions requested.")
                .setUnit(TelemetryNames.DOCUMENTS)
                .build();
        this.commitDuration = meter.histogramBuilder(TelemetryNames.COMMIT_DURATION)
                .setDescription("Duration of commits.")
                .setUnit(TelemetryNames.SECONDS)
                .build();
        this.graphDuration = meter.histogramBuilder(TelemetryNames.GRAPH_DURATION)
                .setDescription(
                        "Duration of neighbor graph insertions and rebuilds, which follow the indexing of documents.")
                .setUnit(TelemetryNames.SECONDS)
                .build();
        this.mergeDuration = meter.histogramBuilder(TelemetryNames.MERGE_DURATION)
                .setDescription("Duration of forced merges into one segment, commit excluded.")
                .setUnit(TelemetryNames.SECONDS)
                .build();
    }

    /**
     * Creates the instrumentation for an OpenTelemetry instance.
     *
     * @param openTelemetry the OpenTelemetry instance
     * @return the instrumentation
     */
    public static Telemetry of(OpenTelemetry openTelemetry) {
        return new Telemetry(openTelemetry);
    }

    /**
     * Runs a retrieval in a span, and records its duration and the number of documents it scored.
     *
     * @param retriever the name of the retriever
     * @param request the request
     * @param retrieval the retrieval
     * @return the response of the retrieval
     */
    public Response retrieve(String retriever, Request request, Supplier<Response> retrieval) {
        Attributes attributes = Attributes.of(TelemetryNames.RETRIEVER, retriever);
        Span span = tracer.spanBuilder(TelemetryNames.RETRIEVE_SPAN)
                .setAllAttributes(attributes)
                .setAttribute(TelemetryNames.LIMIT, (long) request.limit())
                .startSpan();
        long start = System.nanoTime();
        Scope scope = span.makeCurrent();
        try {
            Response response = retrieval.get();
            Response.Statistics statistics = response.statistics();
            span.setAttribute(TelemetryNames.HITS, (long) response.hits().size());
            span.setAttribute(TelemetryNames.SEEDS, (long) statistics.seeds());
            span.setAttribute(TelemetryNames.SCORED, (long) statistics.scored());
            span.setAttribute(TelemetryNames.ITERATIONS, (long) statistics.iterations());
            retrieveDuration.record(secondsSince(start), attributes);
            retrieveScored.record(statistics.scored(), attributes);
            return response;
        } catch (RuntimeException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR);
            retrieveDuration.record(
                    secondsSince(start),
                    attributes.toBuilder()
                            .put(TelemetryNames.ERROR_TYPE, e.getClass().getName())
                            .build());
            throw e;
        } finally {
            scope.close();
            span.end();
        }
    }

    /**
     * Records documents added or replaced.
     *
     * @param count the number of documents
     */
    public void documentsAdded(int count) {
        documentsAdded.add(count);
    }

    /**
     * Records document deletions requested.
     *
     * @param count the number of ids to delete
     */
    public void documentsDeleted(int count) {
        documentsDeleted.add(count);
    }

    /**
     * Records the duration of a commit.
     *
     * @param duration the duration
     */
    public void commitDuration(Duration duration) {
        commitDuration.record(duration.toNanos() / NANOS_PER_SECOND);
    }

    /**
     * Records the duration of an insertion of documents into the neighbor graph, or of a rebuild of the graph.
     *
     * @param duration the duration
     */
    public void graphDuration(Duration duration) {
        graphDuration.record(duration.toNanos() / NANOS_PER_SECOND);
    }

    /**
     * Records the duration of a forced merge.
     *
     * @param duration the duration
     */
    public void mergeDuration(Duration duration) {
        mergeDuration.record(duration.toNanos() / NANOS_PER_SECOND);
    }

    private static double secondsSince(long startNanos) {
        return (System.nanoTime() - startNanos) / NANOS_PER_SECOND;
    }
}
