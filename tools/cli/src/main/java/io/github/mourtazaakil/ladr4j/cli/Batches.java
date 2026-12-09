/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Walks documents in fixed-size batches, for the commands that index or encode in bulk. */
public final class Batches {

    /** Number of documents added by one call to {@link Corpus#add(List)}. */
    public static final int SIZE = 1000;

    private static final int BATCHES_PER_REPORT = 10;
    private static final int REPORT_INTERVAL = BATCHES_PER_REPORT * SIZE;

    private Batches() {}

    /**
     * Passes the items to an action in consecutive batches of at most {@link #SIZE}, in order.
     *
     * @param items the items
     * @param action what to do with each batch; the batch is a view of {@code items}
     * @param <T> the type of the items
     */
    public static <T> void forEachBatch(List<T> items, Consumer<List<T>> action) {
        for (int start = 0; start < items.size(); start += SIZE) {
            action.accept(items.subList(start, Math.min(start + SIZE, items.size())));
        }
    }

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
        var added = new AtomicInteger();
        forEachBatch(documents, batch -> {
            corpus.add(batch);
            int done = added.addAndGet(batch.size());
            if (done % REPORT_INTERVAL == 0 && done < total) {
                out.print(Messages.format("index.progress", done, total));
                out.flush();
            }
        });
    }
}
