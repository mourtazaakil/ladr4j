/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.metric.Metric;
import io.github.mourtazaakil.ladr4j.bench.metric.NdcgMetric;
import io.github.mourtazaakil.ladr4j.bench.metric.RecallMetric;
import io.github.mourtazaakil.ladr4j.bench.run.Benchmark;
import io.github.mourtazaakil.ladr4j.bench.run.BenchmarkReport;
import io.github.mourtazaakil.ladr4j.bench.run.CachedEncoder;
import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * Compares the retrievers on a BEIR dataset: indexes the dataset once, then reports quality, latency and the number of
 * documents scored by each retriever.
 */
@Command(
        name = "bench",
        description = "Compare BM25, dense, hybrid and LADR retrieval on a BEIR dataset.",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class)
final class BenchCommand implements Callable<Integer> {

    private static final String DEFAULT_DATASET = "scifact";
    private static final String DEFAULT_SPLIT = "test";
    private static final int NDCG_CUTOFF = 10;
    private static final int SHORT_RECALL_CUTOFF = 10;
    private static final int LONG_RECALL_CUTOFF = 100;
    private static final String DATASETS_DIRECTORY = "datasets";
    private static final String CORPORA_DIRECTORY = "corpora";
    private static final String CORPUS_NAME_SEPARATOR = "-";
    private static final String DOCUMENT_COUNT_PREFIX = "n";
    private static final double MILLIS_PER_SECOND = 1000.0;
    private static final String VECTORS_DIRECTORY = "vectors";
    private static final String VECTORS_EXTENSION = ".vectors";

    @Spec
    @SuppressWarnings("NullAway.Init") // Injected by picocli before call() runs.
    private CommandSpec spec;

    @Option(
            names = "--dataset",
            defaultValue = DEFAULT_DATASET,
            description = "BEIR dataset name (default: ${DEFAULT-VALUE}).")
    private String dataset = DEFAULT_DATASET;

    @Option(
            names = "--split",
            defaultValue = DEFAULT_SPLIT,
            description = "Split of the judgments (default: ${DEFAULT-VALUE}).")
    private String split = DEFAULT_SPLIT;

    @Mixin
    private final ModelOptions modelOptions = new ModelOptions();

    @Mixin
    private final GraphOptions graphOptions = new GraphOptions();

    @Option(names = "--queries", description = "Evaluate only this many queries, the first ones by id (default: all).")
    private @Nullable Integer queryLimit;

    @Option(
            names = "--documents",
            description = "Index only this many documents: those judged for the queries, then a fixed sample of the"
                    + " others (default: all).")
    private @Nullable Integer documentLimit;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        BeirDataset loaded = BeirDataset.load(
                BeirDataset.download(dataset, modelOptions.cache().resolve(DATASETS_DIRECTORY)), split);
        BeirDataset queried = queryLimit == null ? loaded : loaded.withQueryLimit(queryLimit);
        BeirDataset data = documentLimit == null ? queried : queried.withCorpusLimit(documentLimit);
        String modelName = modelOptions.model().name().toLowerCase(Locale.ROOT);
        Path corpusPath = modelOptions.cache().resolve(CORPORA_DIRECTORY).resolve(corpusDirectoryName(modelName));
        Path vectorsPath = modelOptions
                .cache()
                .resolve(VECTORS_DIRECTORY)
                .resolve(dataset + CORPUS_NAME_SEPARATOR + modelName + VECTORS_EXTENSION);
        try (OnnxEncoder onnxEncoder = modelOptions.openEncoder();
                CachedEncoder encoder = CachedEncoder.open(onnxEncoder, vectorsPath, modelName);
                Corpus corpus = Corpus.open(
                        corpusPath, Corpus.Config.of(encoder).withGraphDegree(graphOptions.graphDegree()))) {
            int requested = data.queries().size();
            if (corpus.size() != data.corpus().size()) {
                out.printf(
                        Locale.ROOT,
                        "Indexing %d documents into %s...%n",
                        data.corpus().size(),
                        corpusPath);
                out.flush();
                Batches.addAll(corpus, data.corpus(), out);
                corpus.commit();
                requested += data.corpus().size();
            }
            // Encoding every query now keeps the encoder out of the latencies measured below.
            data.queries().values().forEach(encoder::encodeQuery);
            out.printf(
                    Locale.ROOT,
                    "Encoded %d vectors in %.1f s; %d served from the cache %s. Encoding is excluded from the"
                            + " latencies below.%n%n",
                    encoder.computedVectors(),
                    encoder.computingTime().toMillis() / MILLIS_PER_SECOND,
                    requested - encoder.computedVectors(),
                    vectorsPath);
            BenchmarkReport report = Benchmark.of(Benchmark.Config.defaults()).run(data, retrievers(corpus), metrics());
            out.print(report.toMarkdown());
            out.flush();
        }
        return 0;
    }

    /** The corpus directory name; a limited corpus gets the requested document count, as its content differs. */
    private String corpusDirectoryName(String modelName) {
        var parts = new ArrayList<>(List.of(dataset, modelName, Integer.toString(graphOptions.graphDegree())));
        if (documentLimit != null) {
            parts.add(DOCUMENT_COUNT_PREFIX + documentLimit);
        }
        return String.join(CORPUS_NAME_SEPARATOR, parts);
    }

    private static Map<String, Retriever> retrievers(Corpus corpus) {
        Map<String, Retriever> retrievers = new LinkedHashMap<>();
        for (RetrieverStrategy strategy : RetrieverStrategy.values()) {
            retrievers.put(strategy.label(), strategy.create(corpus));
        }
        return retrievers;
    }

    private static List<Metric> metrics() {
        return List.of(
                NdcgMetric.at(NDCG_CUTOFF), RecallMetric.at(SHORT_RECALL_CUTOFF), RecallMetric.at(LONG_RECALL_CUTOFF));
    }
}
