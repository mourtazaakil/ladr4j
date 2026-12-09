/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.cli.option.CorpusOptions;
import io.github.mourtazaakil.ladr4j.cli.option.FilterParser;
import io.github.mourtazaakil.ladr4j.cli.option.ModelOptions;
import io.github.mourtazaakil.ladr4j.cli.option.OpenedCorpus;
import io.github.mourtazaakil.ladr4j.cli.option.OptionChecks;
import io.github.mourtazaakil.ladr4j.cli.option.RetrieverOptions;
import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import io.github.mourtazaakil.ladr4j.core.retrieval.Hit;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.io.PrintWriter;
import java.util.List;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** Searches a corpus and prints the ranked hits: rank, score, id and the first line of the text. */
@Command(name = "search", mixinStandardHelpOptions = true, versionProvider = VersionProvider.class)
public final class SearchCommand implements Runnable {

    SearchCommand() {}

    private static final String WORD_SEPARATOR = " ";
    private static final int DEFAULT_LIMIT = 5;
    private static final int PREVIEW_LENGTH = 120;

    @Spec
    @SuppressWarnings("NullAway.Init") // Injected by picocli before call() runs.
    private CommandSpec spec;

    @Mixin
    private final CorpusOptions corpusOptions = new CorpusOptions();

    @Mixin
    private final ModelOptions modelOptions = new ModelOptions();

    @Mixin
    private final RetrieverOptions retrieverOptions = new RetrieverOptions();

    @Option(names = "--limit")
    private int limit = DEFAULT_LIMIT;

    @Option(names = "--filter", paramLabel = "<key=value>")
    private List<String> filters = List.of();

    @Parameters(paramLabel = "<query>", arity = "1..*", descriptionKey = "query")
    private List<String> query = List.of();

    @Override
    public void run() {
        OptionChecks.atLeast("--limit", limit, 1);
        PrintWriter out = spec.commandLine().getOut();
        Request request = Request.of(String.join(WORD_SEPARATOR, query), limit);
        Optional<Filter> filter = FilterParser.parse(filters);
        try (OpenedCorpus opened = corpusOptions.openExisting(modelOptions)) {
            Retriever retriever = retrieverOptions.create(opened.corpus());
            List<Hit> hits = retriever
                    .retrieve(filter.map(request::withFilter).orElse(request))
                    .hits();
            if (hits.isEmpty()) {
                out.println(Messages.format("search.no-hits"));
            }
            for (int index = 0; index < hits.size(); index++) {
                Hit hit = hits.get(index);
                out.print(Messages.format(
                        "search.hit",
                        index + 1,
                        hit.score(),
                        hit.document().id(),
                        preview(hit.document().text())));
            }
            out.flush();
        }
    }

    // The first line only, and no more than fits a line of a terminal beside the score and the id.
    private static String preview(String text) {
        int end = text.indexOf('\n');
        return text.substring(0, Math.min(end < 0 ? text.length() : end, PREVIEW_LENGTH))
                .stripTrailing();
    }
}
