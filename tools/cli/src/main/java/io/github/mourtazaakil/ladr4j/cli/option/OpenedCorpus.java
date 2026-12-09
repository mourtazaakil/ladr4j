/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;

/**
 * A corpus together with the encoder it was opened with, closed together.
 *
 * @param encoder the encoder, owned by this value
 * @param corpus the corpus, owned by this value
 */
public record OpenedCorpus(OnnxEncoder encoder, Corpus corpus) implements AutoCloseable {

    /** Closes the corpus, then the encoder it uses. */
    @Override
    public void close() {
        try {
            corpus.close();
        } finally {
            encoder.close();
        }
    }
}
