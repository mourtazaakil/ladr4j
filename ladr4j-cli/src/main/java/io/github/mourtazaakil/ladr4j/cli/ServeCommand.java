/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import io.github.mourtazaakil.ladr4j.mcp.Ladr4jMcpServer;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;

/**
 * Serves a corpus to MCP-capable agents over standard input and output, until the agent closes its end. Standard
 * output carries the protocol, so the command prints nothing else there; logs go to standard error.
 */
@Command(
        name = "serve",
        description = "Serve a corpus to MCP-capable agents over standard input and output.",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class)
final class ServeCommand implements Callable<Integer> {

    @Mixin
    private final CorpusOptions corpusOptions = new CorpusOptions();

    @Mixin
    private final ModelOptions modelOptions = new ModelOptions();

    @Mixin
    private final RetrieverOptions retrieverOptions = new RetrieverOptions();

    @Override
    public Integer call() {
        try (OpenedCorpus opened = corpusOptions.openExisting(modelOptions);
                Ladr4jMcpServer server = Ladr4jMcpServer.of(retrieverOptions.create(opened.corpus()))) {
            server.serveStdio();
        }
        return 0;
    }
}
