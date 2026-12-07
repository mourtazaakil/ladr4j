/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import java.net.URI;

/** Builds the URLs of the files of a Hugging Face model repository. */
public final class HuggingFaceHub {

    private static final String BASE_URL = "https://huggingface.co/";
    private static final String RESOLVE_SEGMENT = "/resolve/";
    private static final String SEPARATOR = "/";

    private HuggingFaceHub() {}

    /**
     * Returns the URL that serves a file of a repository at an exact revision.
     *
     * @param repository the repository, as {@code owner/name}
     * @param revision the commit SHA, branch or tag
     * @param path the path of the file in the repository, using {@code /} as separator
     * @return the URL of the file
     */
    public static URI fileUri(String repository, String revision, String path) {
        return URI.create(BASE_URL + repository + RESOLVE_SEGMENT + revision + SEPARATOR + path);
    }
}
