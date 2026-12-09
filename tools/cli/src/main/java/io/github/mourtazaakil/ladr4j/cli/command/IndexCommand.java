/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import io.github.mourtazaakil.ladr4j.cli.option.CorpusOptions;
import io.github.mourtazaakil.ladr4j.cli.option.ModelOptions;
import io.github.mourtazaakil.ladr4j.cli.option.OpenedCorpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
 * {@code text}, and an optional {@code metadata} object of string values. The whole file is read and checked before
 * the corpus is opened, so that a malformed line leaves the corpus untouched.
 */
@Command(
        name = "index",
        description = "Add the documents of a JSON Lines file to a corpus, creating the corpus if needed.",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class)
public final class IndexCommand implements Callable<Integer> {

    IndexCommand() {}

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    /** One line of the input file. */
    private record InputLine(
            @Nullable String id,
            @Nullable String text,
            @Nullable Map<String, @Nullable Object> metadata) {

        Document toDocument() {
            return Document.of(id == null ? "" : id, text == null ? "" : text, stringMetadata());
        }

        private Map<String, String> stringMetadata() {
            Map<String, String> strings = new LinkedHashMap<>();
            if (metadata != null) {
                metadata.forEach((key, value) -> {
                    if (!(value instanceof String string)) {
                        throw new IllegalArgumentException(
                                String.format(Locale.ROOT, "metadata '%s' must be a string, got %s", key, value));
                    }
                    strings.put(key, string);
                });
            }
            return strings;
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
                            + " per line; metadata values are strings and metadata is optional. The file is checked"
                            + " before the corpus is opened. A document whose id is already in the corpus is replaced."
                            + " An encoding or index failure midway may leave the batches already added committed.")
    private Path input = Path.of("");

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        List<Document> documents = readDocuments();
        try (OpenedCorpus opened = corpusOptions.open(modelOptions)) {
            Corpus corpus = opened.corpus();
            Batches.addAll(corpus, documents, out);
            corpus.commit();
            out.printf(
                    Locale.ROOT,
                    "Indexed %d documents into %s (%d in the corpus).%n",
                    documents.size(),
                    corpusOptions.path(),
                    corpus.size());
            out.flush();
        }
        return 0;
    }

    private List<Document> readDocuments() {
        if (!Files.isRegularFile(input) || !Files.isReadable(input)) {
            throw new IllegalArgumentException(String.format(Locale.ROOT, "--input %s is not a readable file", input));
        }
        List<Document> documents = new ArrayList<>();
        int lineNumber = 0;
        try (BufferedReader reader = Files.newBufferedReader(input, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (!line.isBlank()) {
                    documents.add(parse(line, lineNumber));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return documents;
    }

    private Document parse(String line, int lineNumber) {
        try {
            return MAPPER.readValue(line, InputLine.class).toDocument();
        } catch (JacksonException | IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    String.format(Locale.ROOT, "%s, line %d: %s", input, lineNumber, e.getMessage()), e);
        }
    }
}
