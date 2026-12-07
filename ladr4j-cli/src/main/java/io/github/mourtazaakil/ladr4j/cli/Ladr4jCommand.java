/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;

/** The {@code ladr4j} command: groups the subcommands of the command-line tool. */
@Command(
        name = "ladr4j",
        description = "Lexically-accelerated dense retrieval on Apache Lucene.",
        mixinStandardHelpOptions = true,
        subcommands = {BenchCommand.class})
public final class Ladr4jCommand {

    private Ladr4jCommand() {}

    /**
     * Runs the command line.
     *
     * @param arguments the command-line arguments
     */
    public static void main(String[] arguments) {
        System.exit(new CommandLine(new Ladr4jCommand()).execute(arguments));
    }
}
