/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.encoder.onnx.Model;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.nio.file.Path;
import picocli.CommandLine.Option;

/** The options that choose the embedding model and where it is cached, shared by the commands that encode text. */
final class ModelOptions {

    private static final String MODELS_DIRECTORY = "models";

    @Option(
            names = "--model",
            defaultValue = "MULTILINGUAL_E5_SMALL",
            description = "Embedding model, one of ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private Model model = Model.MULTILINGUAL_E5_SMALL;

    @Option(
            names = "--cache",
            defaultValue = "${user.home}/.cache/ladr4j",
            description = "Directory of downloaded models, and of the datasets and corpora that a command"
                    + " keeps there (default: ${DEFAULT-VALUE}).")
    private Path cache = Path.of("");

    /** Returns the chosen model. */
    Model model() {
        return model;
    }

    /** Returns the cache directory. */
    Path cache() {
        return cache;
    }

    /** Opens the encoder of the chosen model, downloading the model into the cache the first time. */
    OnnxEncoder openEncoder() {
        return OnnxEncoder.open(model, cache.resolve(MODELS_DIRECTORY));
    }
}
