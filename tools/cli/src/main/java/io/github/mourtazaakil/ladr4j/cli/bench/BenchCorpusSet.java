/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The corpora a {@code bench} run uses, closed together.
 *
 * @param byKind the open corpora, each under the kind it was opened as
 */
record BenchCorpusSet(Map<BenchCorpus, Corpus> byKind) implements AutoCloseable {

    /**
     * Opens the given corpora. If one fails to open, those already open are closed before the failure propagates.
     *
     * @param kinds the corpora to open
     * @param opener opens one corpus
     */
    static BenchCorpusSet open(Collection<BenchCorpus> kinds, Function<BenchCorpus, Corpus> opener) {
        Map<BenchCorpus, Corpus> opened = new EnumMap<>(BenchCorpus.class);
        try {
            for (BenchCorpus kind : kinds) {
                opened.put(kind, opener.apply(kind));
            }
        } catch (RuntimeException e) {
            for (Corpus corpus : opened.values()) {
                try {
                    corpus.close();
                } catch (RuntimeException suppressed) {
                    e.addSuppressed(suppressed);
                }
            }
            throw e;
        }
        return new BenchCorpusSet(opened);
    }

    /** Closes every corpus, even if closing one fails; the first failure is thrown with the others suppressed. */
    @Override
    public void close() {
        @Nullable RuntimeException failure = null;
        for (Corpus corpus : byKind.values()) {
            try {
                corpus.close();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
