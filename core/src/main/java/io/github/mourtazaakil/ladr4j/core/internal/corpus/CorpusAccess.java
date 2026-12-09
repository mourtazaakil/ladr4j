/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.corpus;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Lets retrievers reach the store behind a {@link Corpus} without exposing it in the API.
 *
 * <p>{@code Corpus} installs the accessor once, when it is initialized, which any caller holding a corpus has already
 * triggered.
 */
public final class CorpusAccess {

    private static volatile @Nullable Function<Corpus, CorpusStore> accessor;

    private CorpusAccess() {}

    /**
     * Installs the accessor; called once, by {@code Corpus}.
     *
     * @param newAccessor returns the store of a corpus
     * @throws IllegalStateException if an accessor is already installed
     */
    public static synchronized void install(Function<Corpus, CorpusStore> newAccessor) {
        if (accessor != null) {
            throw new IllegalStateException("the corpus accessor is already installed");
        }
        accessor = newAccessor;
    }

    /**
     * Returns the store behind a corpus.
     *
     * @param corpus the corpus
     * @return its store
     */
    public static CorpusStore store(Corpus corpus) {
        var current = accessor;
        if (current == null) {
            throw new IllegalStateException("the corpus accessor is not installed");
        }
        return current.apply(corpus);
    }
}
