/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import picocli.CommandLine.Option;

/** The option that chooses the vector indexes of a corpus, shared by the commands that open or create one. */
public final class VectorIndexOptions {

    // Every index by default, so that every retriever of the command line works on a corpus it creates; a corpus that
    // only serves some of them is cheaper to build and smaller.
    @Option(names = "--vector-indexes", split = ",", paramLabel = "<index>")
    private Set<VectorIndex> vectorIndexes = EnumSet.allOf(VectorIndex.class);

    /** Creates the options; picocli fills them from the command line. */
    public VectorIndexOptions() {}

    /**
     * Returns a configuration that maintains the chosen indexes.
     *
     * @param config the configuration to extend
     * @return the extended configuration
     * @throws IllegalArgumentException if no index was chosen
     */
    public Corpus.Config applyTo(Corpus.Config config) {
        check();
        VectorIndex[] indexes = vectorIndexes.toArray(VectorIndex[]::new);
        return config.withVectorIndexes(indexes[0], Arrays.copyOfRange(indexes, 1, indexes.length));
    }

    /**
     * Checks the options, which needs no encoder.
     *
     * @throws IllegalArgumentException if no index was chosen
     */
    public void check() {
        if (vectorIndexes.isEmpty()) {
            throw new IllegalArgumentException(Messages.format("error.vector-indexes-empty"));
        }
    }
}
