/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.encoder.onnx.Model;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.nio.file.Path;
import picocli.CommandLine.Option;

/** The options that choose the embedding model and where it is cached, shared by the commands that encode text. */
public final class ModelOptions {

    /** Creates the options; picocli fills them from the command line. */
    public ModelOptions() {}

    private static final String MODELS_DIRECTORY = "models";
    private static final Model DEFAULT_MODEL = Model.MULTILINGUAL_E5_SMALL;
    private static final String DEFAULT_CACHE = "${user.home}/.cache/ladr4j";

    @Option(
            names = "--model",
            description = "Embedding model, one of ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private Model model = DEFAULT_MODEL;

    @Option(
            names = "--cache",
            defaultValue = DEFAULT_CACHE,
            description = "Directory of downloaded models, and of the datasets and corpora that a command"
                    + " keeps there (default: ${DEFAULT-VALUE}).")
    private Path cache = Path.of("");

    /**
     * Returns the chosen model.
     *
     * @return the model
     */
    public Model model() {
        return model;
    }

    /**
     * Returns the cache directory.
     *
     * @return the directory
     */
    public Path cache() {
        return cache;
    }

    /**
     * Opens the encoder of the chosen model, downloading the model into the cache the first time.
     *
     * @return the encoder, to close
     */
    public OnnxEncoder openEncoder() {
        return OnnxEncoder.open(model, cache.resolve(MODELS_DIRECTORY));
    }
}
