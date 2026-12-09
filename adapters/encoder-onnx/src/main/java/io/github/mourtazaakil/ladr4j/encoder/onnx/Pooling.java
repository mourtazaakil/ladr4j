/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx;

/** How the vectors of the tokens of a text are combined into one vector for the whole text. */
public enum Pooling {

    /** The average of the vectors of the tokens, padding excluded. */
    MEAN,

    /** The vector of the first token, the {@code [CLS]} token of BERT-style models. */
    CLS
}
