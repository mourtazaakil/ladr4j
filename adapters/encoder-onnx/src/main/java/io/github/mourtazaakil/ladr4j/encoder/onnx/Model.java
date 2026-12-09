/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx;

import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * Hugging Face models that {@link OnnxEncoder} can download and run, each with the settings its authors recommend.
 *
 * <p>Every preset is pinned to an exact commit of its repository, and every file is verified against a SHA-256 that is
 * recorded here, so a given constant always yields the same embeddings.
 */
public enum Model {

    /**
     * {@code intfloat/multilingual-e5-small}: 384 dimensions, 100 languages, mean pooling, unit-length vectors. The
     * model expects the prefixes {@code "query: "} and {@code "passage: "}.
     */
    MULTILINGUAL_E5_SMALL(
            "intfloat/multilingual-e5-small",
            "614241f622f53c4eeff9890bdc4f31cfecc418b3",
            "onnx/model.onnx",
            "ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665",
            "tokenizer.json",
            "0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39",
            new OnnxEncoder.Config(
                    Pooling.MEAN,
                    true,
                    "query: ",
                    "passage: ",
                    Defaults.MAX_TOKENS,
                    Defaults.BATCH_SIZE,
                    VectorSimilarityFunction.DOT_PRODUCT)),

    /**
     * {@code BAAI/bge-small-en-v1.5}: 384 dimensions, English, CLS pooling, unit-length vectors. The model expects an
     * instruction in front of queries and none in front of passages.
     */
    BGE_SMALL_EN_V1_5(
            "BAAI/bge-small-en-v1.5",
            "5c38ec7c405ec4b44b94cc5a9bb96e735b38267a",
            "onnx/model.onnx",
            "828e1496d7fabb79cfa4dcd84fa38625c0d3d21da474a00f08db0f559940cf35",
            "tokenizer.json",
            "d241a60d5e8f04cc1b2b3e9ef7a4921b27bf526d9f6050ab90f9267a1f9e5c66",
            new OnnxEncoder.Config(
                    Pooling.CLS,
                    true,
                    "Represent this sentence for searching relevant passages: ",
                    "",
                    Defaults.MAX_TOKENS,
                    Defaults.BATCH_SIZE,
                    VectorSimilarityFunction.DOT_PRODUCT));

    private final String repository;
    private final String revision;
    private final String modelPath;
    private final String modelSha256;
    private final String tokenizerPath;
    private final String tokenizerSha256;
    // Config is a record of enums, strings and primitives, hence immutable; Error Prone only knows annotated types.
    @SuppressWarnings("ImmutableEnumChecker")
    private final OnnxEncoder.Config config;

    Model(
            String repository,
            String revision,
            String modelPath,
            String modelSha256,
            String tokenizerPath,
            String tokenizerSha256,
            OnnxEncoder.Config config) {
        this.repository = repository;
        this.revision = revision;
        this.modelPath = modelPath;
        this.modelSha256 = modelSha256;
        this.tokenizerPath = tokenizerPath;
        this.tokenizerSha256 = tokenizerSha256;
        this.config = config;
    }

    /**
     * Returns the Hugging Face repository of the model.
     *
     * @return the repository, as {@code owner/name}
     */
    public String repository() {
        return repository;
    }

    /**
     * Returns the commit of the repository that this preset is pinned to.
     *
     * @return the full commit SHA
     */
    public String revision() {
        return revision;
    }

    /**
     * Returns the location of the ONNX file in the repository.
     *
     * @return the path, using {@code /} as separator
     */
    public String modelPath() {
        return modelPath;
    }

    /**
     * Returns the SHA-256 of the ONNX file.
     *
     * @return the hash, in lowercase hexadecimal
     */
    public String modelSha256() {
        return modelSha256;
    }

    /**
     * Returns the location of the tokenizer definition in the repository.
     *
     * @return the path, using {@code /} as separator
     */
    public String tokenizerPath() {
        return tokenizerPath;
    }

    /**
     * Returns the SHA-256 of the tokenizer definition.
     *
     * @return the hash, in lowercase hexadecimal
     */
    public String tokenizerSha256() {
        return tokenizerSha256;
    }

    /**
     * Returns the settings the model's authors recommend.
     *
     * @return the configuration used by {@link OnnxEncoder#open(Model)}
     */
    public OnnxEncoder.Config config() {
        return config;
    }

    /** Values shared by the presets; a nested class because an enum constant cannot read the enum's own constants. */
    private static final class Defaults {

        static final int MAX_TOKENS = 512;
        static final int BATCH_SIZE = 32;

        private Defaults() {}
    }
}
