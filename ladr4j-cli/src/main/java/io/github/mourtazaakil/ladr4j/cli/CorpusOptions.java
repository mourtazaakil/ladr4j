/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import picocli.CommandLine.Option;

/** The options that locate a corpus, shared by the commands that open one. */
final class CorpusOptions {

    @Option(
            names = "--corpus",
            required = true,
            paramLabel = "<dir>",
            description = "Directory of the corpus: created by 'index' if it does not exist.")
    private Path corpus = Path.of("");

    @Option(
            names = "--graph-degree",
            defaultValue = "32",
            description = "Neighbors per document in the graph; a corpus can only be reopened with the degree it was"
                    + " created with (default: ${DEFAULT-VALUE}).")
    private int graphDegree = Corpus.Config.DEFAULT_GRAPH_DEGREE;

    /**
     * Opens the corpus, creating it when the directory does not exist.
     *
     * @param models where the encoder of the corpus comes from
     * @return the corpus and its encoder
     */
    OpenedCorpus open(ModelOptions models) {
        OnnxEncoder encoder = models.openEncoder();
        try {
            return new OpenedCorpus(
                    encoder, Corpus.open(corpus, Corpus.Config.of(encoder).withGraphDegree(graphDegree)));
        } catch (RuntimeException e) {
            encoder.close();
            throw e;
        }
    }

    /**
     * Opens a corpus that must already exist, so that a mistyped directory is an error rather than an empty corpus.
     *
     * @param models where the encoder of the corpus comes from
     * @return the corpus and its encoder
     * @throws IllegalArgumentException if the directory does not exist
     */
    OpenedCorpus openExisting(ModelOptions models) {
        if (!Files.isDirectory(corpus)) {
            throw new IllegalArgumentException(String.format(
                    Locale.ROOT, "there is no corpus at %s: create one with the 'index' command", corpus));
        }
        return open(models);
    }

    /** Returns the directory of the corpus. */
    Path path() {
        return corpus;
    }
}
