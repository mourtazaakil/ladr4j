/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import picocli.CommandLine.Option;

/** The option that chooses the retriever, shared by the commands that query a corpus. */
public final class RetrieverOptions {

    private static final RetrieverStrategy DEFAULT_STRATEGY = RetrieverStrategy.ADAPTIVE_LADR;

    /** Creates the options; picocli fills them from the command line. */
    public RetrieverOptions() {}

    @Option(
            names = "--retriever",
            description = "Retrieval strategy, one of ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private RetrieverStrategy strategy = DEFAULT_STRATEGY;

    /**
     * Creates the chosen retriever over a corpus.
     *
     * @param corpus the corpus to query
     * @return the retriever
     */
    public Retriever create(Corpus corpus) {
        return strategy.create(corpus);
    }
}
