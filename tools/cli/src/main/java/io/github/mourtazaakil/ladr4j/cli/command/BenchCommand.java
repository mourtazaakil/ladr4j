/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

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
import io.github.mourtazaakil.ladr4j.cli.option.GraphOptions;
import io.github.mourtazaakil.ladr4j.cli.option.ModelOptions;
import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * Compares the retrievers on a BEIR dataset: indexes the dataset into the corpora, built from the same vectors, that the
 * chosen methods need (see {@link BenchCorpus}), then reports the cost of building each, and the quality, latency and
 * number of documents scored by each retriever, run on the corpus it needs.
 */
@Command(
        name = "bench",
        description = "Compare BM25, dense, hybrid and LADR retrieval on a BEIR dataset.",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class)
public final class BenchCommand implements Callable<Integer> {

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

    @Option(
            names = "--reindex",
            description =
                    "Delete the indexed corpora (only those of this run, under the cache) and build them again, to"
                            + " measure the cost of each build.")
    private boolean reindex;

    @Option(
            names = "--merge",
            negatable = true,
            defaultValue = "true",
            fallbackValue = "true",
            description = "Merge each index into one segment after building it, and report the cost as part of that"
                    + " build, so that methods are compared on a single segment (default: ${DEFAULT-VALUE})."
                    + " A reused corpus is left as it is.")
    private boolean merge = true;

    @Option(
            names = "--limit",
            defaultValue = "" + Benchmark.Config.DEFAULT_LIMIT,
            description = "Hits requested per query (default: ${DEFAULT-VALUE}); at least the largest recall cutoff"
                    + " (" + LONG_RECALL_CUTOFF + ") for that recall to be meaningful.")
    private int limit = Benchmark.Config.DEFAULT_LIMIT;

    @Option(
            names = "--warmup",
            defaultValue = "" + Benchmark.Config.DEFAULT_WARMUP_QUERIES,
            description = "Queries each method answers before any is measured (default: ${DEFAULT-VALUE}). They are"
                    + " queries that are not measured when --queries leaves some out, the first measured ones"
                    + " otherwise. Raise it to bring the page cache to a steady state when the index does not fit in"
                    + " memory.")
    private int warmup = Benchmark.Config.DEFAULT_WARMUP_QUERIES;

    @Option(
            names = "--sweep",
            description = "Run each method over a grid of its own parameters (HNSW and RRF candidate count, LADR seed"
                    + " count and expansion width) instead of its defaults, to compare quality/latency curves.")
    private boolean sweep;

    @Option(
            names = "--methods",
            split = ",",
            paramLabel = "<method>",
            description = "Run only these methods, comma-separated, among ${COMPLETION-CANDIDATES} (default: all)."
                    + " Only the corpora they need are opened, so each method can be measured in its own JVM, with its"
                    + " own page cache.")
    private @Nullable List<RetrieverStrategy> methods;

    @Option(names = "--csv", paramLabel = "<file>", description = "Also write the results to this CSV file.")
    private @Nullable Path csvFile;

    @Override
    public Integer call() {
        if (warmup < 0) {
            throw new ParameterException(spec.commandLine(), "--warmup must not be negative, but was " + warmup);
        }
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
        List<RetrieverStrategy> chosen = methods == null ? List.of(RetrieverStrategy.values()) : methods;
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
                OpenedCorpora opened = OpenedCorpora.open(needed, kind -> open(kind, paths, queryEncoder))) {
            Map<BenchCorpus, Corpus> corpora = opened.byKind();
            // The queries to warm up on are encoded here too: encoding must not happen during the warm-up.
            List<String> warmupQueries =
                    loaded.spareQueries(data).stream().limit(warmup).toList();
            int requested = data.queries().size()
                    + warmupQueries.size()
                    + prepareCorpora(needed, corpora, paths, data, encoder, out);
            pinQueries(queryEncoder, data, warmupQueries);
            out.printf(
                    Locale.ROOT,
                    "Encoded %d vectors in %.1f s; %d served from the cache %s. Encoding is excluded from the"
                            + " latencies below.%n%n",
                    encoder.computedVectors(),
                    encoder.computingTime().toMillis() / MILLIS_PER_SECOND,
                    requested - encoder.computedVectors(),
                    vectorsFile);
            runAndReport(data, warmupQueries, corpora, chosen, out);
        }
        return 0;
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
                kind.in(paths),
                Corpus.Config.of(encoder)
                        .withGraphDegree(graphOptions.graphDegree())
                        .withVectorIndexes(kind.index()));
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
            out.printf(Locale.ROOT, "== %s ==%n%n", kind.label());
            if (corpus.size() != documents) {
                out.printf(Locale.ROOT, "Indexing %d documents into %s...%n", documents, path);
                out.flush();
                out.printf(
                        Locale.ROOT,
                        "%n%s%n",
                        BenchIndexing.build(corpus, path, data, encoder, merge, out)
                                .toMarkdown());
            } else {
                out.printf(
                        Locale.ROOT,
                        "Reusing the corpus %s (%d documents, %.1f MiB on disk); use --reindex to measure the build.%n%n",
                        path,
                        corpus.size(),
                        IndexingReport.sizeOnDisk(path) / BYTES_PER_MEBIBYTE);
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
            List<RetrieverStrategy> chosen,
            PrintWriter out) {
        Map<String, Retriever> compared = sweep
                ? BenchRetrievers.sweep(corpora, limit, EnumSet.copyOf(chosen))
                : BenchRetrievers.defaults(corpora, chosen);
        BenchmarkReport report =
                Benchmark.of(new Benchmark.Config(limit, warmup)).run(data, warmupQueries, compared, metrics());
        out.print(report.toMarkdown());
        if (csvFile != null) {
            writeCsv(csvFile, report);
            out.printf(Locale.ROOT, "%nResults written to %s.%n", csvFile);
        }
        out.flush();
    }

    private static void writeCsv(Path file, BenchmarkReport report) {
        try {
            Files.writeString(file, report.toCsv());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Metric> metrics() {
        return List.of(
                NdcgMetric.at(NDCG_CUTOFF), RecallMetric.at(SHORT_RECALL_CUTOFF), RecallMetric.at(LONG_RECALL_CUTOFF));
    }
}
