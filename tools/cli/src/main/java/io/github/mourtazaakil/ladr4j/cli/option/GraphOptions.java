/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import picocli.CommandLine.Option;

/** The option that sizes the neighbor graph of a corpus, shared by the commands that open or build one. */
public final class GraphOptions {

    /** Creates the options; picocli fills them from the command line. */
    public GraphOptions() {}

    @Option(
            names = "--graph-degree",
            defaultValue = "" + Corpus.Config.DEFAULT_GRAPH_DEGREE,
            description = "Neighbors per document in the graph; a corpus can only be reopened with the degree it was"
                    + " created with (default: ${DEFAULT-VALUE}).")
    private int graphDegree = Corpus.Config.DEFAULT_GRAPH_DEGREE;

    /**
     * Returns the number of neighbors per document.
     *
     * @return the graph degree
     */
    public int graphDegree() {
        return graphDegree;
    }
}
