/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.encoder.onnx.OnnxEncoder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

/** The options that locate a corpus, shared by the commands that open one. */
public final class CorpusOptions {

    // The subdirectory where a corpus keeps its Lucene index, which holds the commits that make it a corpus.
    private static final String LUCENE_DIRECTORY = "lucene";

    /** Creates the options; picocli fills them from the command line. */
    public CorpusOptions() {}

    @Option(names = "--corpus", required = true, paramLabel = "<dir>")
    private Path corpus = Path.of("");

    @Mixin
    private final GraphOptions graphOptions = new GraphOptions();

    @Mixin
    private final VectorIndexOptions vectorIndexOptions = new VectorIndexOptions();

    /**
     * Opens the corpus, creating it when the directory does not exist.
     *
     * @param modelOptions where the encoder of the corpus comes from
     * @return the corpus and its encoder
     */
    public OpenedCorpus open(ModelOptions modelOptions) {
        // Before the encoder: opening it may download a model, which a bad option must not wait for.
        graphOptions.check();
        vectorIndexOptions.check();
        OnnxEncoder encoder = modelOptions.openEncoder();
        try {
            Corpus.Config config = vectorIndexOptions.applyTo(graphOptions.applyTo(Corpus.Config.of(encoder)));
            return new OpenedCorpus(encoder, Corpus.open(corpus, config));
        } catch (RuntimeException e) {
            encoder.close();
            throw e;
        }
    }

    /**
     * Opens a corpus that must already exist, so that a mistyped directory is an error rather than an empty corpus. The
     * graph degree and the vector indexes must be repeated as they were when it was created.
     *
     * @param modelOptions where the encoder of the corpus comes from
     * @return the corpus and its encoder
     * @throws IllegalArgumentException if the directory holds no index
     */
    public OpenedCorpus openExisting(ModelOptions modelOptions) {
        if (!hasIndex()) {
            throw new IllegalArgumentException(Messages.format("error.no-corpus", corpus));
        }
        return open(modelOptions);
    }

    // Checked on an existing directory only: opening a Lucene directory creates it.
    boolean hasIndex() {
        Path index = corpus.resolve(LUCENE_DIRECTORY);
        if (!Files.isDirectory(index)) {
            return false;
        }
        try (Directory directory = FSDirectory.open(index)) {
            return DirectoryReader.indexExists(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Returns the directory of the corpus.
     *
     * @return the directory
     */
    public Path path() {
        return corpus;
    }
}
