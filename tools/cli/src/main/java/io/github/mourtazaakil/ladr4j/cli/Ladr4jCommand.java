/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.cli.bench.BenchCommand;
import io.github.mourtazaakil.ladr4j.cli.command.IndexCommand;
import io.github.mourtazaakil.ladr4j.cli.command.SearchCommand;
import io.github.mourtazaakil.ladr4j.cli.command.ServeCommand;
import io.github.mourtazaakil.ladr4j.cli.command.VersionProvider;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.util.Objects;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.ParseResult;

/** The {@code ladr4j} command: groups the subcommands of the command-line tool. */
@Command(
        name = "ladr4j",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class,
        subcommands = {IndexCommand.class, SearchCommand.class, ServeCommand.class, BenchCommand.class})
public final class Ladr4jCommand {

    private Ladr4jCommand() {}

    /**
     * Runs the command line.
     *
     * @param arguments the command-line arguments
     */
    public static void main(String[] arguments) {
        System.exit(commandLine().execute(arguments));
    }

    static CommandLine commandLine() {
        return new CommandLine(new Ladr4jCommand())
                .setResourceBundle(Messages.bundle())
                .setCaseInsensitiveEnumValuesAllowed(true)
                .setExecutionExceptionHandler(Ladr4jCommand::report);
    }

    // A failure of a command is told in one line on standard error; one the command did not anticipate, which is a
    // defect or an unexpected failure of the system, also gets its stack trace.
    private static int report(Exception exception, CommandLine commandLine, ParseResult parseResult) {
        PrintWriter err = commandLine.getErr();
        err.println(commandLine.getColorScheme().errorText(headline(exception)));
        if (!(exception instanceof IllegalArgumentException || exception instanceof IllegalStateException)) {
            exception.printStackTrace(err);
        }
        return commandLine.getCommandSpec().exitCodeOnExecutionException();
    }

    // An I/O failure keeps the context its wrapper gives, such as the file being opened, followed by its cause, whose
    // message may be a bare path; a wrapper without a message of its own gives way to the message of its cause.
    static String headline(Exception exception) {
        if (exception instanceof UncheckedIOException io && io.getCause() != null) {
            IOException cause = io.getCause();
            return Objects.equals(io.getMessage(), cause.toString())
                    ? Objects.toString(cause.getMessage(), cause.toString())
                    : io.getMessage() + ": " + cause;
        }
        return Objects.toString(exception.getMessage(), exception.toString());
    }
}
