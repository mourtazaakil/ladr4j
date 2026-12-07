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
import io.github.mourtazaakil.ladr4j.bench.run.CachingEncoder;
import io.github.mourtazaakil.ladr4j.core.AdaptiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.Bm25Retriever;
import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.ExactDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.HnswDenseRetriever;
import io.github.mourtazaakil.ladr4j.core.ProactiveLadrRetriever;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import io.github.mourtazaakil.ladr4j.core.RrfHybridRetriever;
import io.github.mourtazaakil.ladr4j.encoder.onnx.Model;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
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
        mixinStandardHelpOptions = true)
final class BenchCommand implements Callable<Integer> {

    private static final int NDCG_CUTOFF = 10;
    private static final int SHORT_RECALL_CUTOFF = 10;
    private static final int LONG_RECALL_CUTOFF = 100;
    private static final String DATASETS_DIRECTORY = "datasets";
    private static final String CORPORA_DIRECTORY = "corpora";
    private static final String MODELS_DIRECTORY = "models";
    private static final String CORPUS_NAME_SEPARATOR = "-";
    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;

    @Spec
    @SuppressWarnings("NullAway.Init") // Injected by picocli before call() runs.
    private CommandSpec spec;

    @Option(
            names = "--dataset",
            defaultValue = "scifact",
            description = "BEIR dataset name (default: ${DEFAULT-VALUE}).")
    private String dataset = "scifact";

    @Option(
            names = "--split",
            defaultValue = "test",
            description = "Split of the judgments (default: ${DEFAULT-VALUE}).")
    private String split = "test";

    @Option(
            names = "--model",
            defaultValue = "MULTILINGUAL_E5_SMALL",
            description = "Embedding model, one of ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private Model model = Model.MULTILINGUAL_E5_SMALL;

    @Option(
            names = "--cache",
            defaultValue = "${user.home}/.cache/ladr4j",
            description = "Directory of downloaded datasets, models and indexed corpora (default: ${DEFAULT-VALUE}).")
    private Path cache = Path.of("");

    @Option(
            names = "--graph-degree",
            defaultValue = "32",
            description = "Neighbors per document in the graph (default: ${DEFAULT-VALUE}).")
    private int graphDegree = Corpus.Config.DEFAULT_GRAPH_DEGREE;

    @Option(names = "--queries", description = "Evaluate only this many queries, the first ones by id (default: all).")
    private @Nullable Integer queryLimit;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        BeirDataset loaded = BeirDataset.load(BeirDataset.download(dataset, cache.resolve(DATASETS_DIRECTORY)), split);
        BeirDataset data = queryLimit == null ? loaded : loaded.withQueryLimit(queryLimit);
        Path corpusPath = cache.resolve(CORPORA_DIRECTORY)
                .resolve(String.join(
                        CORPUS_NAME_SEPARATOR,
                        dataset,
                        model.name().toLowerCase(Locale.ROOT),
                        Integer.toString(graphDegree)));
        try (OnnxEncoder onnxEncoder = OnnxEncoder.open(model, cache.resolve(MODELS_DIRECTORY));
                Corpus corpus = Corpus.open(
                        corpusPath,
                        Corpus.Config.of(CachingEncoder.of(onnxEncoder)).withGraphDegree(graphDegree))) {
            if (corpus.size() != data.corpus().size()) {
                out.printf("Indexing %d documents into %s...%n", data.corpus().size(), corpusPath);
                out.flush();
                corpus.add(data.corpus());
                corpus.commit();
            }
            Duration encoding = encodeQueries(corpus, data);
            out.printf(
                    "Query encoding, excluded from the latencies below: %.2f ms per query on average.%n%n",
                    encoding.toNanos() / NANOS_PER_MILLISECOND / data.queries().size());
            BenchmarkReport report = Benchmark.of(Benchmark.Config.defaults()).run(data, retrievers(corpus), metrics());
            out.print(report.toMarkdown());
            out.flush();
        }
        return 0;
    }

    // Encodes every query once, so that the encoder remembers it and the benchmark measures retrieval only.
    private static Duration encodeQueries(Corpus corpus, BeirDataset data) {
        long start = System.nanoTime();
        data.queries().values().forEach(corpus.config().encoder()::encodeQuery);
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private static Map<String, Retriever> retrievers(Corpus corpus) {
        Map<String, Retriever> retrievers = new LinkedHashMap<>();
        retrievers.put("BM25", Bm25Retriever.of(corpus));
        retrievers.put("Dense, exact", ExactDenseRetriever.of(corpus));
        retrievers.put("Dense, HNSW", HnswDenseRetriever.of(corpus));
        retrievers.put("Hybrid, RRF", RrfHybridRetriever.of(corpus));
        retrievers.put("LADR, proactive", ProactiveLadrRetriever.of(corpus));
        retrievers.put("LADR, adaptive", AdaptiveLadrRetriever.of(corpus));
        return retrievers;
    }

    private static List<Metric> metrics() {
        return List.of(
                NdcgMetric.at(NDCG_CUTOFF), RecallMetric.at(SHORT_RECALL_CUTOFF), RecallMetric.at(LONG_RECALL_CUTOFF));
    }
}
