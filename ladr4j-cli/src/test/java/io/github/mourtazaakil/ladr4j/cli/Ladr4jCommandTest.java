/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import picocli.CommandLine;

class Ladr4jCommandTest {

    private static final String VALID_LINE = "{\"id\": \"a\", \"text\": \"alpha\"}";

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"index", "search", "serve", "bench"})
    void printsTheToolNameAndVersionForVersion(String subcommand) {
        Run run = Run.of(subcommand, "--version");

        assertThat(run.exitCode()).isZero();
        assertThat(run.out()).startsWith("ladr4j ");
    }

    @Test
    void printsTheToolNameAndVersionForVersionOfTheTool() {
        Run run = Run.of("--version");

        assertThat(run.exitCode()).isZero();
        assertThat(run.out()).startsWith("ladr4j ");
    }

    @Test
    void indexReportsAMissingInputWithoutCreatingTheCorpus() {
        Path corpus = directory.resolve("corpus");

        Run run = index(corpus, directory.resolve("missing.jsonl"));

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("missing.jsonl");
        assertThat(corpus).doesNotExist();
    }

    @Test
    void indexReportsAMalformedLineWithItsFileAndNumberWithoutCreatingTheCorpus() throws IOException {
        Path corpus = directory.resolve("corpus");
        Path input = Files.writeString(directory.resolve("documents.jsonl"), VALID_LINE + "\n\nnot json\n");

        Run run = index(corpus, input);

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("documents.jsonl").contains("line 3");
        assertThat(corpus).doesNotExist();
    }

    @Test
    void indexRejectsANullMetadataValueNamingItsKey() throws IOException {
        Path corpus = directory.resolve("corpus");
        Path input = Files.writeString(
                directory.resolve("documents.jsonl"),
                "{\"id\": \"a\", \"text\": \"alpha\", \"metadata\": {\"source\": null}}\n");

        Run run = index(corpus, input);

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("source").contains("line 1").doesNotContain("NullPointerException");
        assertThat(corpus).doesNotExist();
    }

    private Run index(Path corpus, Path input) {
        return Run.of(
                "index",
                "--corpus",
                corpus.toString(),
                "--cache",
                directory.resolve("cache").toString(),
                "--input",
                input.toString());
    }

    @Test
    void benchRejectsANegativeWarmupBeforeAnyWork() {
        Run run = Run.of("bench", "--dataset", "scifact", "--warmup", "-1");

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("--warmup must not be negative");
    }

    /** The outcome of one run of the command line: its exit code and what it printed. */
    record Run(int exitCode, String out, String err) {

        static Run of(String... arguments) {
            StringWriter out = new StringWriter();
            StringWriter err = new StringWriter();
            CommandLine commandLine = Ladr4jCommand.commandLine();
            commandLine.setOut(new PrintWriter(out, true));
            commandLine.setErr(new PrintWriter(err, true));
            return new Run(
                    commandLine.execute(Arrays.copyOf(arguments, arguments.length)), out.toString(), err.toString());
        }
    }
}
