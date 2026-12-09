/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import io.github.mourtazaakil.ladr4j.cli.Batches;
import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.cli.option.CorpusOptions;
import io.github.mourtazaakil.ladr4j.cli.option.ModelOptions;
import io.github.mourtazaakil.ladr4j.cli.option.OpenedCorpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
@Command(name = "index", mixinStandardHelpOptions = true, versionProvider = VersionProvider.class)
public final class IndexCommand implements Runnable {

    IndexCommand() {}

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    /** One line of the input file. */
    private record InputLine(
            @Nullable String id,
            @Nullable String text,
            @Nullable Map<String, @Nullable Object> metadata) {

        Document toDocument() {
            return Document.of(required("id", id), required("text", text), stringMetadata());
        }

        private static String required(String field, @Nullable String value) {
            if (value == null) {
                throw new IllegalArgumentException(Messages.format("error.input-field", field));
            }
            return value;
        }

        private Map<String, String> stringMetadata() {
            Map<String, String> strings = new LinkedHashMap<>();
            if (metadata != null) {
                metadata.forEach((key, value) -> {
                    if (!(value instanceof String string)) {
                        throw new IllegalArgumentException(Messages.format("error.input-metadata", key, value));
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

    @Option(names = "--input", required = true, paramLabel = "<file.jsonl>")
    private Path input = Path.of("");

    @Override
    public void run() {
        PrintWriter out = spec.commandLine().getOut();
        List<Document> documents = readDocuments();
        try (OpenedCorpus opened = corpusOptions.open(modelOptions)) {
            Corpus corpus = opened.corpus();
            Batches.addAll(corpus, documents, out);
            corpus.commit();
            out.print(Messages.format("index.done", documents.size(), corpusOptions.path(), corpus.size()));
            out.flush();
        }
    }

    private List<Document> readDocuments() {
        if (!Files.isRegularFile(input) || !Files.isReadable(input)) {
            throw new IllegalArgumentException(Messages.format("error.input-unreadable", input));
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
            throw new IllegalArgumentException(Messages.format("error.input-read", input, lineNumber, e), e);
        }
        return documents;
    }

    private Document parse(String line, int lineNumber) {
        try {
            return MAPPER.readValue(line, InputLine.class).toDocument();
        } catch (JacksonException e) {
            throw invalid(lineNumber, e.getOriginalMessage(), e);
        } catch (IllegalArgumentException e) {
            throw invalid(lineNumber, e.getMessage(), e);
        }
    }

    private IllegalArgumentException invalid(int lineNumber, @Nullable String message, Exception cause) {
        return new IllegalArgumentException(Messages.format("error.input-line", input, lineNumber, message), cause);
    }
}
