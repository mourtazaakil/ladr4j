/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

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
import io.github.mourtazaakil.ladr4j.bench.run.ResourceMeter;
import io.github.mourtazaakil.ladr4j.bench.run.ResourceUsage;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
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
    private static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;
    private static final String MERGE_PHASE = "Merge";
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
        BeirDataset loaded = BeirDataset.load(
                BeirDataset.download(dataset, modelOptions.cache().resolve(DATASETS_DIRECTORY)), split);
        BeirDataset queried = queryLimit == null ? loaded : loaded.withQueryLimit(queryLimit);
        BeirDataset data = documentLimit == null ? queried : queried.withCorpusLimit(documentLimit);
        String modelName = modelOptions.model().name().toLowerCase(Locale.ROOT);
        Path corporaPath = modelOptions.cache().resolve(CORPORA_DIRECTORY);
        String stem = corpusStem(modelName);
        Map<BenchCorpus, Path> corpusPaths = new EnumMap<>(BenchCorpus.class);
        for (BenchCorpus kind : BenchCorpus.values()) {
            corpusPaths.put(kind, corporaPath.resolve(kind.directoryName(stem, graphOptions.graphDegree())));
        }
        Path vectorsPath = modelOptions
                .cache()
                .resolve(VECTORS_DIRECTORY)
                .resolve(dataset + CORPUS_NAME_SEPARATOR + modelName + VECTORS_EXTENSION);
        out.println(Environment.current().toLine());
        out.println();
        List<RetrieverStrategy> chosen = methods == null ? List.of(RetrieverStrategy.values()) : methods;
        Set<BenchCorpus> needed = BenchCorpus.needed(chosen);
        if (reindex) {
            needed.forEach(kind -> deleteCorpus(corporaPath, kind.in(corpusPaths)));
        }
        // Each method runs on the corpus that holds what it needs and nothing else, so that the lifecycle cost of an
        // approach (build, merge, size) is not charged with an index it does not use.
        // The model is opened only if a vector is missing from the cache: it takes hundreds of mebibytes of native
        // memory, which a run that finds every vector cached must not spend, least of all under a memory limit.
        try (CachedEncoder encoder = CachedEncoder.openLazily(modelOptions::openEncoder, vectorsPath, modelName);
                // The retrievers ask for the vector of every query they answer: they get it from memory, so that no
                // read of the vector file lands in the disk reads measured per method.
                PinnedQueryEncoder queryEncoder = new PinnedQueryEncoder(encoder);
                OpenedCorpora opened = OpenedCorpora.open(needed, kind -> open(kind, corpusPaths, queryEncoder))) {
            Map<BenchCorpus, Corpus> corpora = opened.byKind();
            // The queries to warm up on are encoded here too: encoding must not happen during the warm-up.
            List<String> warmupQueries =
                    loaded.spareQueries(data).stream().limit(warmup).toList();
            int requested = data.queries().size() + warmupQueries.size();
            boolean built = corpora.values().stream()
                    .anyMatch(corpus -> corpus.size() != data.corpus().size());
            if (built) {
                encodeOnce(data, encoder, out);
                requested += data.corpus().size();
            }
            for (BenchCorpus kind : needed) {
                Corpus corpus = kind.in(corpora);
                Path corpusPath = kind.in(corpusPaths);
                out.printf(Locale.ROOT, "== %s ==%n%n", kind.label());
                if (corpus.size() != data.corpus().size()) {
                    out.printf(
                            Locale.ROOT,
                            "Indexing %d documents into %s...%n",
                            data.corpus().size(),
                            corpusPath);
                    out.flush();
                    IndexingReport build = build(corpus, corpusPath, data, encoder, out);
                    out.printf(Locale.ROOT, "%n%s%n", build.toMarkdown());
                } else {
                    out.printf(
                            Locale.ROOT,
                            "Reusing the corpus %s (%d documents, %.1f MiB on disk); use --reindex to measure the"
                                    + " build.%n%n",
                            corpusPath,
                            corpus.size(),
                            IndexingReport.sizeOnDisk(corpusPath) / BYTES_PER_MEBIBYTE);
                }
            }
            // Encoding every query now keeps the encoder out of the latencies measured below.
            queryEncoder.pin(data.queries().values());
            queryEncoder.pin(warmupQueries);
            out.printf(
                    Locale.ROOT,
                    "Encoded %d vectors in %.1f s; %d served from the cache %s. Encoding is excluded from the"
                            + " latencies below.%n%n",
                    encoder.computedVectors(),
                    encoder.computingTime().toMillis() / MILLIS_PER_SECOND,
                    requested - encoder.computedVectors(),
                    vectorsPath);
            Map<String, Retriever> compared =
                    sweep ? SweepGrid.retrievers(corpora, limit, EnumSet.copyOf(chosen)) : retrievers(corpora, chosen);
            Benchmark.Config config = new Benchmark.Config(limit, warmup);
            BenchmarkReport report = Benchmark.of(config).run(data, warmupQueries, compared, metrics());
            out.print(report.toMarkdown());
            if (csvFile != null) {
                writeCsv(csvFile, report);
                out.printf(Locale.ROOT, "%nResults written to %s.%n", csvFile);
            }
            out.flush();
        }
        return 0;
    }

    private Corpus open(BenchCorpus kind, Map<BenchCorpus, Path> paths, Encoder encoder) {
        return Corpus.open(
                kind.in(paths),
                Corpus.Config.of(encoder)
                        .withGraphDegree(graphOptions.graphDegree())
                        .withVectorIndexes(kind.index()));
    }

    /**
     * Encodes the documents before any corpus is built, so that every build reads the vectors from the cache and its
     * wall time does not depend on which corpus is built first. Encoding is a cost of the data, not of an index.
     */
    private static void encodeOnce(BeirDataset data, CachedEncoder encoder, PrintWriter out) {
        out.printf(
                Locale.ROOT,
                "Encoding the %d documents once, for every corpus below (already encoded vectors are reused)...%n%n",
                data.corpus().size());
        out.flush();
        List<Document> documents = data.corpus();
        for (int start = 0; start < documents.size(); start += Batches.SIZE) {
            int end = Math.min(start + Batches.SIZE, documents.size());
            encoder.encodePassages(
                    documents.subList(start, end).stream().map(Document::text).toList());
        }
    }

    /** Adds the dataset to an empty corpus, commits and merges it as asked, measuring what each step costs. */
    private IndexingReport build(
            Corpus corpus, Path corpusPath, BeirDataset data, CachedEncoder encoder, PrintWriter out) {
        long computedBefore = encoder.computedVectors();
        Duration encodingBefore = encoder.computingTime();
        ResourceMeter meter = ResourceMeter.start();
        Batches.addAll(corpus, data.corpus(), out);
        corpus.commit();
        ResourceUsage usage = meter.stop();
        List<IndexingReport.Phase> phases = merge ? List.of(mergePhase(corpus, out)) : List.of();
        return new IndexingReport(
                data.corpus().size(),
                usage,
                encoder.computingTime().minus(encodingBefore),
                encoder.computedVectors() - computedBefore,
                phases,
                IndexingReport.sizeOnDisk(corpusPath));
    }

    private static void writeCsv(Path file, BenchmarkReport report) {
        try {
            Files.writeString(file, report.toCsv());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Merges the index into one segment, measuring what it costs. */
    private static IndexingReport.Phase mergePhase(Corpus corpus, PrintWriter out) {
        out.printf(Locale.ROOT, "Merging the index into one segment...%n");
        out.flush();
        ResourceMeter meter = ResourceMeter.start();
        corpus.forceMerge();
        return new IndexingReport.Phase(MERGE_PHASE, meter.stop());
    }

    /**
     * What the content of a corpus depends on, apart from its indexes: a limited corpus gets the requested document
     * count, as its content differs.
     */
    private String corpusStem(String modelName) {
        var parts = new ArrayList<>(List.of(dataset, modelName));
        if (documentLimit != null) {
            parts.add(DOCUMENT_COUNT_PREFIX + documentLimit);
        }
        return String.join(CORPUS_NAME_SEPARATOR, parts);
    }

    /**
     * Deletes a corpus directory so that it is built again. Only a direct child of the corpora directory of the cache
     * is deleted: anything else is refused, so that a wrong path can never remove user data.
     */
    static void deleteCorpus(Path corporaDirectory, Path corpus) {
        Path parent = corpus.toAbsolutePath().normalize().getParent();
        if (parent == null || !parent.equals(corporaDirectory.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException(
                    "Refusing to delete " + corpus + ": it is not a corpus directory under " + corporaDirectory);
        }
        if (!Files.exists(corpus)) {
            return;
        }
        try (Stream<Path> files = Files.walk(corpus)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Creates the retrievers of the given strategies with their default parameters, each over the corpus it needs. */
    static Map<String, Retriever> retrievers(Map<BenchCorpus, Corpus> corpora, Collection<RetrieverStrategy> methods) {
        Map<String, Retriever> retrievers = new LinkedHashMap<>();
        for (RetrieverStrategy strategy : EnumSet.copyOf(methods)) {
            retrievers.put(
                    strategy.label(), strategy.create(BenchCorpus.of(strategy).in(corpora)));
        }
        return retrievers;
    }

    private static List<Metric> metrics() {
        return List.of(
                NdcgMetric.at(NDCG_CUTOFF), RecallMetric.at(SHORT_RECALL_CUTOFF), RecallMetric.at(LONG_RECALL_CUTOFF));
    }
}
