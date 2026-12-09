/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import io.github.mourtazaakil.ladr4j.cli.option.CorpusOptions;
import io.github.mourtazaakil.ladr4j.cli.option.FilterParser;
import io.github.mourtazaakil.ladr4j.cli.option.ModelOptions;
import io.github.mourtazaakil.ladr4j.cli.option.OpenedCorpus;
import io.github.mourtazaakil.ladr4j.cli.option.RetrieverOptions;
import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import io.github.mourtazaakil.ladr4j.core.retrieval.Hit;
import io.github.mourtazaakil.ladr4j.core.retrieval.Request;
import io.github.mourtazaakil.ladr4j.core.retrieval.Retriever;
import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** Searches a corpus and prints the ranked hits: rank, score, id and the first line of the text. */
@Command(
        name = "search",
        description = "Search a corpus and print the best passages.",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class)
public final class SearchCommand implements Callable<Integer> {

    SearchCommand() {}

    private static final String WORD_SEPARATOR = " ";
    private static final int DEFAULT_LIMIT = 5;
    private static final String NO_HITS = "No passage matches the query.";

    @Spec
    @SuppressWarnings("NullAway.Init") // Injected by picocli before call() runs.
    private CommandSpec spec;

    @Mixin
    private final CorpusOptions corpusOptions = new CorpusOptions();

    @Mixin
    private final ModelOptions modelOptions = new ModelOptions();

    @Mixin
    private final RetrieverOptions retrieverOptions = new RetrieverOptions();

    @Option(
            names = "--limit",
            defaultValue = "" + DEFAULT_LIMIT,
            description = "Maximum number of passages to print (default: ${DEFAULT-VALUE}).")
    private int limit = DEFAULT_LIMIT;

    @Option(
            names = "--filter",
            paramLabel = "<key=value>",
            description = "Keep only the documents whose metadata has this value; repeat the option to add conditions:"
                    + " several values for the same key accept any of them, different keys must all match.")
    private List<String> filters = List.of();

    @Parameters(paramLabel = "<query>", arity = "1..*", description = "What to look for, in natural language.")
    private List<String> query = List.of();

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        Request request = Request.of(String.join(WORD_SEPARATOR, query), limit);
        Optional<Filter> filter = FilterParser.parse(filters);
        try (OpenedCorpus opened = corpusOptions.openExisting(modelOptions)) {
            Retriever retriever = retrieverOptions.create(opened.corpus());
            List<Hit> hits = retriever
                    .retrieve(filter.map(request::withFilter).orElse(request))
                    .hits();
            if (hits.isEmpty()) {
                out.println(NO_HITS);
            }
            for (int index = 0; index < hits.size(); index++) {
                Hit hit = hits.get(index);
                out.printf(
                        Locale.ROOT,
                        "%2d  %.4f  %s  %s%n",
                        index + 1,
                        hit.score(),
                        hit.document().id(),
                        hit.document().text().lines().findFirst().orElse(""));
            }
            out.flush();
        }
        return 0;
    }
}
