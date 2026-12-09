/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.encoder.CachedEncoder;
import io.github.mourtazaakil.ladr4j.bench.encoder.PinnedQueryEncoder;
import io.github.mourtazaakil.ladr4j.bench.metric.Metric;
import io.github.mourtazaakil.ladr4j.bench.metric.NdcgMetric;
import io.github.mourtazaakil.ladr4j.bench.metric.RecallMetric;
import io.github.mourtazaakil.ladr4j.bench.run.Benchmark;
import io.github.mourtazaakil.ladr4j.bench.run.BenchmarkReport;
import io.github.mourtazaakil.ladr4j.bench.run.Environment;
import io.github.mourtazaakil.ladr4j.bench.run.IndexingReport;
import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.cli.command.VersionProvider;
import io.github.mourtazaakil.ladr4j.cli.option.GraphOptions;
import io.github.mourtazaakil.ladr4j.cli.option.ModelOptions;
import io.github.mourtazaakil.ladr4j.cli.option.OptionChecks;
import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * Compares the retrievers on a BEIR dataset: indexes the dataset into the corpora, built from the same vectors, that the
 * chosen methods need (see {@link BenchCorpus}), then reports the cost of building each, and the quality, latency and
 * number of documents scored by each retriever, run on the corpus it needs.
 */
@Command(name = "bench", mixinStandardHelpOptions = true, versionProvider = VersionProvider.class)
public final class BenchCommand implements Runnable {

    BenchCommand() {}

    private static final String DEFAULT_DATASET = "scifact";
    private static final String DEFAULT_SPLIT = "test";
    private static final int NDCG_CUTOFF = 10;
    private static final int SHORT_RECALL_CUTOFF = 10;
    private static final int LONG_RECALL_CUTOFF = 100;
    private static final String DATASETS_DIRECTORY = "datasets";
    private static final String CORPORA_DIRECTORY = "corpora";
    private static final double MILLIS_PER_SECOND = 1000.0;
    private static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;

    @Spec
    @SuppressWarnings("NullAway.Init") // Injected by picocli before call() runs.
    private CommandSpec spec;

    @Option(names = "--dataset")
    private String dataset = DEFAULT_DATASET;

    @Option(names = "--split")
    private String split = DEFAULT_SPLIT;

    @Mixin
    private final ModelOptions modelOptions = new ModelOptions();

    @Mixin
    private final GraphOptions graphOptions = new GraphOptions();

    @Option(names = "--queries")
    private @Nullable Integer queryLimit;

    @Option(names = "--documents")
    private @Nullable Integer documentLimit;

    @Option(names = "--reindex")
    private boolean reindex;

    @Option(names = "--merge", negatable = true, defaultValue = "true", fallbackValue = "true")
    private boolean merge = true;

    @Option(names = "--limit")
    private int limit = Benchmark.Config.DEFAULT_LIMIT;

    @Option(names = "--warmup")
    private int warmup = Benchmark.Config.DEFAULT_WARMUP_QUERIES;

    @Option(names = "--sweep")
    private boolean sweep;

    @Option(names = "--methods", split = ",", paramLabel = "<method>")
    private @Nullable List<RetrieverStrategy> methods;

    @Option(names = "--csv", paramLabel = "<file>")
    private @Nullable Path csvFile;

    @Override
    public void run() {
        Set<RetrieverStrategy> chosen = chosenMethods();
        validate();
        PrintWriter out = spec.commandLine().getOut();
        BeirDataset loaded = loadDataset();
        BeirDataset data = limited(loaded);
        String modelName = modelOptions.model().name().toLowerCase(Locale.ROOT);
        Path corporaDirectory = modelOptions.cache().resolve(CORPORA_DIRECTORY);
        Map<BenchCorpus, Path> paths = BenchCorpora.paths(
                corporaDirectory, BenchCorpora.stem(dataset, modelName, documentLimit), graphOptions.graphDegree());
        Path vectorsFile = BenchCorpora.vectorsFile(modelOptions.cache(), dataset, modelName);
        out.println(Environment.current().toLine());
        out.println();
        Set<BenchCorpus> needed = BenchCorpus.needed(chosen);
        if (reindex) {
            needed.forEach(kind -> BenchCorpora.delete(corporaDirectory, kind.in(paths)));
        }
        // Each method runs on the corpus that holds what it needs and nothing else, so that the lifecycle cost of an
        // approach (build, merge, size) is not charged with an index it does not use.
        // The model is opened only if a vector is missing from the cache: it takes hundreds of mebibytes of native
        // memory, which a run that finds every vector cached must not spend, least of all under a memory limit.
        try (CachedEncoder encoder = CachedEncoder.openLazily(modelOptions::openEncoder, vectorsFile, modelName);
                // The retrievers ask for the vector of every query they answer: they get it from memory, so that no
                // read of the vector file lands in the disk reads measured per method.
                PinnedQueryEncoder queryEncoder = new PinnedQueryEncoder(encoder);
                BenchCorpusSet opened = BenchCorpusSet.open(needed, kind -> open(kind, paths, queryEncoder))) {
            Map<BenchCorpus, Corpus> corpora = opened.byKind();
            // The queries to warm up on are encoded here too: encoding must not happen during the warm-up.
            List<String> warmupQueries =
                    loaded.spareQueries(data).stream().limit(warmup).toList();
            int encodedDocuments = prepareCorpora(needed, corpora, paths, data, encoder, out);
            pinQueries(queryEncoder, data, warmupQueries);
            out.print(Messages.format(
                    "bench.encoded",
                    encoder.computedVectors(),
                    encoder.computingTime().toMillis() / MILLIS_PER_SECOND,
                    requestedTexts(data, warmupQueries, encodedDocuments).size() - encoder.computedVectors(),
                    vectorsFile));
            runAndReport(data, warmupQueries, corpora, chosen, out);
        }
    }

    /** Normalizes {@code --methods} into the set to run, in the order of the strategies; every method by default. */
    private Set<RetrieverStrategy> chosenMethods() {
        if (methods == null) {
            return EnumSet.allOf(RetrieverStrategy.class);
        }
        Set<RetrieverStrategy> chosen = EnumSet.noneOf(RetrieverStrategy.class);
        chosen.addAll(methods);
        if (chosen.isEmpty()) {
            throw new IllegalArgumentException(Messages.format("error.methods-empty"));
        }
        return chosen;
    }

    /** Rejects a bad option before the dataset is downloaded or a corpus is opened. */
    private void validate() {
        OptionChecks.singleSegment("--dataset", dataset);
        graphOptions.check();
        if (queryLimit != null) {
            OptionChecks.atLeast("--queries", queryLimit, 1);
        }
        if (documentLimit != null) {
            OptionChecks.atLeast("--documents", documentLimit, 1);
        }
        OptionChecks.atLeast("--limit", limit, LONG_RECALL_CUTOFF);
        OptionChecks.atLeast("--warmup", warmup, 0);
        if (csvFile != null) {
            OptionChecks.existingParent("--csv", csvFile);
        }
    }

    private BeirDataset loadDataset() {
        return BeirDataset.load(
                BeirDataset.download(dataset, modelOptions.cache().resolve(DATASETS_DIRECTORY)), split);
    }

    private BeirDataset limited(BeirDataset loaded) {
        BeirDataset queried = queryLimit == null ? loaded : loaded.withQueryLimit(queryLimit);
        return documentLimit == null ? queried : queried.withCorpusLimit(documentLimit);
    }

    private Corpus open(BenchCorpus kind, Map<BenchCorpus, Path> paths, Encoder encoder) {
        return Corpus.open(
                kind.in(paths), graphOptions.applyTo(Corpus.Config.of(encoder)).withVectorIndexes(kind.index()));
    }

    /** The distinct texts that the encoder was asked for: the queries, and the documents when corpora were built. */
    private static Set<String> requestedTexts(BeirDataset data, List<String> warmupQueries, int encodedDocuments) {
        Set<String> texts = new HashSet<>(data.queries().values());
        texts.addAll(warmupQueries);
        if (encodedDocuments > 0) {
            data.corpus().forEach(document -> texts.add(document.text()));
        }
        return texts;
    }

    /** Builds the corpora that are not complete and reports each; returns how many documents were encoded for it. */
    private int prepareCorpora(
            Set<BenchCorpus> needed,
            Map<BenchCorpus, Corpus> corpora,
            Map<BenchCorpus, Path> paths,
            BeirDataset data,
            CachedEncoder encoder,
            PrintWriter out) {
        int documents = data.corpus().size();
        boolean built = corpora.values().stream().anyMatch(corpus -> corpus.size() != documents);
        if (built) {
            BenchIndexing.encodeOnce(data, encoder, out);
        }
        for (BenchCorpus kind : needed) {
            Corpus corpus = kind.in(corpora);
            Path path = kind.in(paths);
            out.print(Messages.format("bench.corpus-heading", kind.label()));
            if (corpus.size() != documents) {
                out.print(Messages.format("bench.indexing", documents, path));
                out.flush();
                out.print(Messages.format(
                        "bench.indexing-report",
                        BenchIndexing.build(corpus, path, data, encoder, merge, out)
                                .toMarkdown()));
            } else {
                out.print(Messages.format(
                        "bench.reusing", path, corpus.size(), IndexingReport.sizeOnDisk(path) / BYTES_PER_MEBIBYTE));
            }
        }
        return built ? documents : 0;
    }

    /** Encodes every query now, which keeps the encoder out of the latencies measured afterwards. */
    private static void pinQueries(PinnedQueryEncoder encoder, BeirDataset data, List<String> warmupQueries) {
        encoder.pin(data.queries().values());
        encoder.pin(warmupQueries);
    }

    private void runAndReport(
            BeirDataset data,
            List<String> warmupQueries,
            Map<BenchCorpus, Corpus> corpora,
            Set<RetrieverStrategy> chosen,
            PrintWriter out) {
        Map<String, Retriever> compared =
                sweep ? BenchRetrievers.sweep(corpora, limit, chosen) : BenchRetrievers.defaults(corpora, chosen);
        BenchmarkReport report =
                Benchmark.of(new Benchmark.Config(limit, warmup)).run(data, warmupQueries, compared, metrics());
        out.print(report.toMarkdown());
        if (csvFile != null) {
            writeCsv(csvFile, report);
            out.print(Messages.format("bench.csv-written", csvFile));
        }
        out.flush();
    }

    private static void writeCsv(Path file, BenchmarkReport report) {
        try {
            Files.writeString(file, report.toCsv());
        } catch (IOException e) {
            throw new IllegalArgumentException(Messages.format("error.csv-write", file, e), e);
        }
    }

    private static List<Metric> metrics() {
        return List.of(
                NdcgMetric.at(NDCG_CUTOFF), RecallMetric.at(SHORT_RECALL_CUTOFF), RecallMetric.at(LONG_RECALL_CUTOFF));
    }
}
