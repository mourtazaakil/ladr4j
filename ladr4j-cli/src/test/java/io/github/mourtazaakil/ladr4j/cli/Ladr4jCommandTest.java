/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import picocli.CommandLine;

class Ladr4jCommandTest {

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
