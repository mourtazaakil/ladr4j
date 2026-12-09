/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.PrintWriter;
import java.util.List;

/** Adds documents to a corpus in fixed-size batches, reporting progress, for the commands that index in bulk. */
public final class Batches {

    /** Number of documents added by one call to {@link Corpus#add(List)}. */
    public static final int SIZE = 1000;

    private static final int BATCHES_PER_REPORT = 10;
    private static final int REPORT_INTERVAL = BATCHES_PER_REPORT * SIZE;

    private Batches() {}

    /**
     * Adds the documents in batches of {@link #SIZE}, without committing, and reports every ten batches how many were
     * added. The caller commits: until then the batches already added are pending in the corpus.
     *
     * @param corpus the corpus to add to
     * @param documents the documents, in order
     * @param out where progress is reported
     */
    public static void addAll(Corpus corpus, List<Document> documents, PrintWriter out) {
        int total = documents.size();
        for (int start = 0; start < total; start += SIZE) {
            int end = Math.min(start + SIZE, total);
            corpus.add(documents.subList(start, end));
            if (end % REPORT_INTERVAL == 0 && end < total) {
                out.print(Messages.format("index.progress", end, total));
                out.flush();
            }
        }
    }
}
