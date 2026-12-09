/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.telemetry;

import static io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.retrieval.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.testing.Corpora;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

class TelemetryTest {

    private static final int DIMENSION = 32;
    private static final int DOCUMENT_COUNT = 50;
    private static final int LIMIT = 5;
    private static final long SEED = 11;
    private static final String RETRIEVE_SPAN = "ladr4j.retrieve";
    private static final String GRAPH_DURATION = "ladr4j.corpus.graph.duration";
    private static final AttributeKey<String> RETRIEVER = AttributeKey.stringKey("ladr4j.retriever");

    @RegisterExtension
    static final OpenTelemetryExtension otel = OpenTelemetryExtension.create();

    @TempDir
    Path path;

    @Test
    void recordsOneSpanPerRetrievalNamedAfterTheRetriever() {
        Corpus.Config config =
                Corpus.Config.of(new HashingEncoder(DIMENSION)).withOpenTelemetry(otel.getOpenTelemetry());
        try (Corpus corpus = Corpus.open(path, config)) {
            List<Document> documents = Corpora.randomDocuments(DOCUMENT_COUNT, SEED);
            corpus.add(documents);

            AdaptiveLadrRetriever.of(corpus)
                    .retrieve(Request.of(documents.getFirst().text(), LIMIT));
        }

        assertThat(otel.getSpans())
                .filteredOn(span -> span.getName().equals(RETRIEVE_SPAN))
                .singleElement()
                .satisfies(span -> assertThat(span).hasAttribute(RETRIEVER, "ladr-adaptive"));
    }

    @Test
    void recordsTheDurationOfTheGraphInsertionOfAddedDocuments() {
        Corpus.Config config =
                Corpus.Config.of(new HashingEncoder(DIMENSION)).withOpenTelemetry(otel.getOpenTelemetry());
        try (Corpus corpus = Corpus.open(path, config)) {
            corpus.add(Corpora.randomDocuments(DOCUMENT_COUNT, SEED));
        }

        assertThat(otel.getMetrics())
                .anySatisfy(metric -> assertThat(metric)
                        .hasName(GRAPH_DURATION)
                        .hasHistogramSatisfying(
                                histogram -> histogram.hasPointsSatisfying(point -> point.hasCount(1))));
    }
}
