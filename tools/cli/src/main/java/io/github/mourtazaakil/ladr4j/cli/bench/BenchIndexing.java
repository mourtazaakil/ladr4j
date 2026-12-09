/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import io.github.mourtazaakil.ladr4j.bench.beir.BeirDataset;
import io.github.mourtazaakil.ladr4j.bench.encoder.CachedEncoder;
import io.github.mourtazaakil.ladr4j.bench.run.IndexingReport;
import io.github.mourtazaakil.ladr4j.bench.run.ResourceMeter;
import io.github.mourtazaakil.ladr4j.bench.run.ResourceUsage;
import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.cli.command.Batches;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** The two steps that build the corpora of {@code bench}, each measured so that its cost can be reported. */
final class BenchIndexing {

    private static final String MERGE_PHASE = "Merge";

    private BenchIndexing() {}

    /**
     * Encodes the documents before any corpus is built, so that every build reads the vectors from the cache and its
     * wall time does not depend on which corpus is built first. Encoding is a cost of the data, not of an index.
     */
    static void encodeOnce(BeirDataset data, CachedEncoder encoder, PrintWriter out) {
        out.print(Messages.format("bench.encoding-once", data.corpus().size()));
        out.flush();
        List<Document> documents = data.corpus();
        for (int start = 0; start < documents.size(); start += Batches.SIZE) {
            int end = Math.min(start + Batches.SIZE, documents.size());
            encoder.encodePassages(
                    documents.subList(start, end).stream().map(Document::text).toList());
        }
    }

    /** Adds the dataset to an empty corpus, commits and merges it as asked, measuring what each step costs. */
    static IndexingReport build(
            Corpus corpus, Path corpusPath, BeirDataset data, CachedEncoder encoder, boolean merge, PrintWriter out) {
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

    private static IndexingReport.Phase mergePhase(Corpus corpus, PrintWriter out) {
        out.print(Messages.format("bench.merging"));
        out.flush();
        ResourceMeter meter = ResourceMeter.start();
        corpus.forceMerge();
        return new IndexingReport.Phase(MERGE_PHASE, meter.stop());
    }
}
