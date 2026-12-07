/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import java.util.Optional;

/**
 * The BEIR datasets whose archive checksum is pinned.
 *
 * <p>The checksums are the MD5 sums published in the README of the BEIR project and were confirmed against the
 * archives served by the BEIR download host. MD5 detects a corrupted or truncated download; it is not a defense
 * against a malicious host.
 */
enum BeirArchive {
    SCIFACT("scifact", "5f7d1de60b170fc8027bb7898e2efca1"),
    NFCORPUS("nfcorpus", "a89dba18a62ef92f7d323ec890a0d38d"),
    FIQA("fiqa", "17918ed23cd04fb15047f73e6c3bd9d9"),
    QUORA("quora", "18fb154900ba42a600f84b839c173167"),
    TREC_COVID("trec-covid", "ce62140cb23feb9becf6270d0d1fe6d1");

    private final String datasetName;
    private final String md5;

    BeirArchive(String datasetName, String md5) {
        this.datasetName = datasetName;
        this.md5 = md5;
    }

    /**
     * Returns the pinned checksum of a dataset.
     *
     * @param datasetName the BEIR name of the dataset, for example {@code "scifact"}
     * @return the lowercase hexadecimal MD5 of the archive, empty when no checksum is pinned for the dataset
     */
    static Optional<String> md5Of(String datasetName) {
        for (var archive : values()) {
            if (archive.datasetName.equals(datasetName)) {
                return Optional.of(archive.md5);
            }
        }
        return Optional.empty();
    }
}
