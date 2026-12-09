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

    private static final String OPTION = "--graph-degree";

    @Option(names = OPTION)
    private int graphDegree = Corpus.Config.DEFAULT_GRAPH_DEGREE;

    /**
     * Returns the number of neighbors per document, for what is named after it before an encoder exists to configure.
     *
     * @return the graph degree
     */
    public int graphDegree() {
        return graphDegree;
    }

    /**
     * Returns a configuration with the chosen graph degree.
     *
     * @param config the configuration to extend
     * @return the extended configuration
     */
    public Corpus.Config applyTo(Corpus.Config config) {
        check();
        return config.withGraphDegree(graphDegree);
    }

    /**
     * Checks the options, which needs no encoder.
     *
     * @throws IllegalArgumentException if the graph degree is not positive
     */
    public void check() {
        OptionChecks.atLeast(OPTION, graphDegree, 1);
    }
}
