/**
 * Local sentence embeddings with ONNX Runtime.
 *
 * <p>{@link io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder} loads an ONNX export of a Hugging Face model and its
 * {@code tokenizer.json}, either from a directory or, for a {@link io.github.mourtazaakil.ladr4j.encoder.onnx.Model
 * preset}, from a checksum-verified download.
 */
@NullMarked
package io.github.mourtazaakil.ladr4j.encoder.onnx;

import org.jspecify.annotations.NullMarked;
