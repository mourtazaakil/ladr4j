/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

/** The options that locate a corpus, shared by the commands that open one. */
public final class CorpusOptions {

    /** Creates the options; picocli fills them from the command line. */
    public CorpusOptions() {}

    @Option(
            names = "--corpus",
            required = true,
            paramLabel = "<dir>",
            description = "Directory of the corpus: created by 'index' if it does not exist.")
    private Path corpus = Path.of("");

    @Mixin
    private final GraphOptions graphOptions = new GraphOptions();

    @Mixin
    private final VectorIndexOptions vectorIndexOptions = new VectorIndexOptions();

    /**
     * Opens the corpus, creating it when the directory does not exist.
     *
     * @param modelOptions where the encoder of the corpus comes from
     * @return the corpus and its encoder
     */
    public OpenedCorpus open(ModelOptions modelOptions) {
        OnnxEncoder encoder = modelOptions.openEncoder();
        try {
            Corpus.Config config = Corpus.Config.of(encoder).withGraphDegree(graphOptions.graphDegree());
            return new OpenedCorpus(encoder, Corpus.open(corpus, vectorIndexOptions.applyTo(config)));
        } catch (RuntimeException e) {
            encoder.close();
            throw e;
        }
    }

    /**
     * Opens a corpus that must already exist, so that a mistyped directory is an error rather than an empty corpus.
     *
     * @param modelOptions where the encoder of the corpus comes from
     * @return the corpus and its encoder
     * @throws IllegalArgumentException if the directory does not exist
     */
    public OpenedCorpus openExisting(ModelOptions modelOptions) {
        if (!Files.isDirectory(corpus)) {
            throw new IllegalArgumentException(String.format(
                    Locale.ROOT, "there is no corpus at %s: create one with the 'index' command", corpus));
        }
        return open(modelOptions);
    }

    /**
     * Returns the directory of the corpus.
     *
     * @return the directory
     */
    public Path path() {
        return corpus;
    }
}
