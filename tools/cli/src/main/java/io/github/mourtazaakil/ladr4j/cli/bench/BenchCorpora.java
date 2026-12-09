/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** Where {@code bench} keeps its corpora and vectors under the cache, and how a corpus is deleted to be built again. */
final class BenchCorpora {

    private static final String NAME_SEPARATOR = "-";
    private static final String DOCUMENT_COUNT_PREFIX = "n";
    private static final String VECTORS_DIRECTORY = "vectors";
    private static final String VECTORS_EXTENSION = ".vectors";

    private BenchCorpora() {}

    /**
     * What the content of a corpus depends on, apart from its indexes: a limited corpus gets the requested document
     * count, as its content differs.
     */
    static String stem(String dataset, String modelName, @Nullable Integer documentLimit) {
        var parts = new ArrayList<>(List.of(dataset, modelName));
        if (documentLimit != null) {
            parts.add(DOCUMENT_COUNT_PREFIX + documentLimit);
        }
        return String.join(NAME_SEPARATOR, parts);
    }

    /** Returns the directory of each corpus under the corpora directory. */
    static Map<BenchCorpus, Path> paths(Path corporaDirectory, String stem, int graphDegree) {
        Map<BenchCorpus, Path> paths = new EnumMap<>(BenchCorpus.class);
        for (BenchCorpus kind : BenchCorpus.values()) {
            paths.put(kind, corporaDirectory.resolve(kind.directoryName(stem, graphDegree)));
        }
        return paths;
    }

    /** Returns the file that caches the vectors of a dataset under a model. */
    static Path vectorsFile(Path cache, String dataset, String modelName) {
        return cache.resolve(VECTORS_DIRECTORY).resolve(dataset + NAME_SEPARATOR + modelName + VECTORS_EXTENSION);
    }

    /**
     * Deletes a corpus directory so that it is built again. Only a direct child of the corpora directory of the cache
     * is deleted: anything else is refused, so that a wrong path can never remove user data.
     */
    static void delete(Path corporaDirectory, Path corpus) {
        Path parent = corpus.toAbsolutePath().normalize().getParent();
        if (parent == null || !parent.equals(corporaDirectory.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException(Messages.format("error.delete-refused", corpus, corporaDirectory));
        }
        if (!Files.exists(corpus)) {
            return;
        }
        try (Stream<Path> files = Files.walk(corpus)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
