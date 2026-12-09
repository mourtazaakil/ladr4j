/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import io.github.mourtazaakil.ladr4j.encoder.onnx.Model;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Locates the files of a model preset in a cache directory, downloading the ones that are missing. */
public final class ModelFiles {

    private static final String[] DEFAULT_CACHE_SEGMENTS = {".cache", "ladr4j", "models"};
    private static final String USER_HOME_PROPERTY = "user.home";

    private ModelFiles() {}

    /**
     * Returns the directory of a preset under a cache directory, once both its files are there and verified.
     *
     * @param model the preset
     * @param cacheDirectory the directory that holds downloaded models
     * @return {@code <cacheDirectory>/<repository>/<revision>}
     */
    public static Path directory(Model model, Path cacheDirectory) {
        Path directory = cacheDirectory.resolve(model.repository()).resolve(model.revision());
        fetch(model, model.modelPath(), model.modelSha256(), directory.resolve(OnnxEncoder.MODEL_FILE_NAME));
        fetch(
                model,
                model.tokenizerPath(),
                model.tokenizerSha256(),
                directory.resolve(OnnxEncoder.TOKENIZER_FILE_NAME));
        return directory;
    }

    /**
     * Returns the cache directory used when the caller gives none.
     *
     * @return {@code .cache/ladr4j/models} in the user's home directory
     */
    public static Path defaultCacheDirectory() {
        Path directory = Path.of(System.getProperty(USER_HOME_PROPERTY));
        for (String segment : DEFAULT_CACHE_SEGMENTS) {
            directory = directory.resolve(segment);
        }
        return directory;
    }

    private static void fetch(Model model, String repositoryPath, String sha256, Path target) {
        if (Files.isRegularFile(target)) {
            return;
        }
        Downloader.download(
                HuggingFaceHub.fileUri(model.repository(), model.revision(), repositoryPath), target, sha256);
    }
}
