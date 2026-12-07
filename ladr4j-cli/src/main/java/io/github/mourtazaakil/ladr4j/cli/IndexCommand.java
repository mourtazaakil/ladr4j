/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.core.Corpus;
import io.github.mourtazaakil.ladr4j.core.Document;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adds the documents of a JSON Lines file to a corpus: one JSON object per line, with a mandatory {@code id} and
 * {@code text}, and an optional {@code metadata} object of string values.
 */
@Command(
        name = "index",
        description = "Add the documents of a JSON Lines file to a corpus, creating the corpus if needed.",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class)
final class IndexCommand implements Callable<Integer> {

    private static final int BATCH_SIZE = 256;
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    /** One line of the input file. */
    private record InputLine(
            @Nullable String id,
            @Nullable String text,
            @Nullable Map<String, String> metadata) {

        Document toDocument() {
            return Document.of(id == null ? "" : id, text == null ? "" : text, metadata == null ? Map.of() : metadata);
        }
    }

    @Spec
    @SuppressWarnings("NullAway.Init") // Injected by picocli before call() runs.
    private CommandSpec spec;

    @Mixin
    private final CorpusOptions corpusOptions = new CorpusOptions();

    @Mixin
    private final ModelOptions modelOptions = new ModelOptions();

    @Option(
            names = "--input",
            required = true,
            paramLabel = "<file.jsonl>",
            description =
                    "JSON Lines file: one {\"id\": \"...\", \"text\": \"...\", \"metadata\": {\"key\": \"value\"}}"
                            + " per line; metadata is optional. A document whose id is already in the corpus is replaced.")
    private Path input = Path.of("");

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        try (OpenedCorpus opened = corpusOptions.open(modelOptions)) {
            Corpus corpus = opened.corpus();
            int count = addAll(corpus);
            corpus.commit();
            out.printf(
                    "Indexed %d documents into %s (%d in the corpus).%n", count, corpusOptions.path(), corpus.size());
            out.flush();
        }
        return 0;
    }

    private int addAll(Corpus corpus) {
        int count = 0;
        int lineNumber = 0;
        List<Document> batch = new ArrayList<>(BATCH_SIZE);
        try (BufferedReader reader = Files.newBufferedReader(input, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                batch.add(parse(line, lineNumber));
                if (batch.size() == BATCH_SIZE) {
                    corpus.add(batch);
                    count += batch.size();
                    batch.clear();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        corpus.add(batch);
        return count + batch.size();
    }

    private Document parse(String line, int lineNumber) {
        try {
            return MAPPER.readValue(line, InputLine.class).toDocument();
        } catch (JacksonException | IllegalArgumentException e) {
            throw new IllegalArgumentException(String.format("%s, line %d: %s", input, lineNumber, e.getMessage()), e);
        }
    }
}
