/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.Retriever;
import picocli.CommandLine.Option;

/** The option that chooses the retriever, shared by the commands that query a corpus. */
final class RetrieverOptions {

    @Option(
            names = "--retriever",
            defaultValue = "ADAPTIVE_LADR",
            description = "Retrieval strategy, one of ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private RetrieverStrategy strategy = RetrieverStrategy.ADAPTIVE_LADR;

    /** Creates the chosen retriever over a corpus. */
    Retriever create(Corpus corpus) {
        return strategy.create(corpus);
    }
}
