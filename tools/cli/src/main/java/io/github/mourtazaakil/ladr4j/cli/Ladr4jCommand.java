/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.cli.command.BenchCommand;
import io.github.mourtazaakil.ladr4j.cli.command.IndexCommand;
import io.github.mourtazaakil.ladr4j.cli.command.SearchCommand;
import io.github.mourtazaakil.ladr4j.cli.command.ServeCommand;
import io.github.mourtazaakil.ladr4j.cli.command.VersionProvider;
import java.util.Locale;
import java.util.Objects;
import java.util.ResourceBundle;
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

    /** The help texts of every command and option, kept out of the code. */
    private static final String HELP_BUNDLE = "ladr4j-cli";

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
                .setResourceBundle(ResourceBundle.getBundle(HELP_BUNDLE, Locale.ROOT))
                .setCaseInsensitiveEnumValuesAllowed(true)
                .setExecutionExceptionHandler(Ladr4jCommand::report);
    }

    // A failure of a command is told in one line on standard error, without a stack trace.
    private static int report(Exception exception, CommandLine commandLine, ParseResult parseResult) {
        commandLine
                .getErr()
                .println(commandLine
                        .getColorScheme()
                        .errorText(Objects.toString(exception.getMessage(), exception.toString())));
        return commandLine.getCommandSpec().exitCodeOnExecutionException();
    }
}
