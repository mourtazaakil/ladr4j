/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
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

    @Test
    void indexRejectsALineThatIsNotAnObjectInOneLine() throws IOException {
        Path input = Files.writeString(directory.resolve("documents.jsonl"), "[1, 2]\n");

        Run run = index(directory.resolve("corpus"), input);

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("documents.jsonl").contains("line 1");
        assertThat(run.err().strip().lines()).hasSize(1);
        assertThat(run.err()).doesNotContain("tools.jackson").doesNotContain("[Source");
    }

    @Test
    void indexNamesTheFileOfAnInvalidUtf8Input() throws IOException {
        Path input = directory.resolve("documents.jsonl");
        Files.write(input, new byte[] {'{', '"', (byte) 0xFF, '"', '}', '\n'});

        Run run = index(directory.resolve("corpus"), input);

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("documents.jsonl").contains("line");
        assertThat(run.err()).doesNotContain("at io.github");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"text\": \"alpha\"}", "{\"id\": \"a\"}"})
    void indexRejectsADocumentWithoutIdOrText(String line) throws IOException {
        Path input = Files.writeString(directory.resolve("documents.jsonl"), line + "\n");

        Run run = index(directory.resolve("corpus"), input);

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("line 1").containsAnyOf("'id'", "'text'");
        assertThat(directory.resolve("corpus")).doesNotExist();
    }

    @Test
    void searchReportsAMissingOrEmptyCorpusWithoutCreatingIt() throws IOException {
        Path empty = Files.createDirectory(directory.resolve("empty"));
        Path missing = directory.resolve("missing");

        for (Path corpus : new Path[] {empty, missing}) {
            Run run = Run.of(
                    "search",
                    "--corpus",
                    corpus.toString(),
                    "--cache",
                    directory.resolve("cache").toString(),
                    "query");

            assertThat(run.exitCode()).isNotZero();
            assertThat(run.err()).contains("there is no corpus at " + corpus);
        }
        assertThat(missing).doesNotExist();
        assertThat(empty).isEmptyDirectory();
    }

    @Test
    void reportsAnIoFailureWithTheContextOfItsWrapperAndItsCause() {
        var wrapped = new UncheckedIOException("cannot open the corpus at c", new AccessDeniedException("c/lucene"));
        var bare = new UncheckedIOException(new NoSuchFileException("input.jsonl"));

        assertThat(Ladr4jCommand.headline(wrapped))
                .isEqualTo("cannot open the corpus at c: java.nio.file.AccessDeniedException: c/lucene");
        assertThat(Ladr4jCommand.headline(bare)).isEqualTo("input.jsonl");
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
        assertThat(run.err()).contains("--warmup must be at least 0");
    }

    @Test
    void benchRejectsAnEmptyMethodsValueNamingTheOption() {
        Run run = Run.of("bench", "--methods", "");

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains("--methods");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "--queries=0",
                "--documents=-1",
                "--limit=99",
                "--dataset=../scifact",
                "--csv=missing-directory/results.csv"
            })
    void benchRejectsABadOptionBeforeAnyWork(String option) {
        Run run = Run.of("bench", option, "--cache", directory.toString());

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.err()).contains(option.substring(0, option.indexOf('=')));
        assertThat(directory).isEmptyDirectory();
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
