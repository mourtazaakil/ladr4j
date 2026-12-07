/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Generates reproducible corpora of random texts for tests. */
final class Corpora {

    private static final int VOCABULARY_SIZE = 500;
    private static final int WORDS_PER_DOCUMENT = 12;
    private static final String WORD_PREFIX = "w";
    private static final String ID_PREFIX = "doc-";

    private Corpora() {}

    /** Returns {@code count} documents with ids {@code doc-0, doc-1, ...} and texts drawn from a fixed vocabulary. */
    static List<Document> randomDocuments(int count, long seed) {
        Random random = new Random(seed);
        List<Document> documents = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            documents.add(Document.of(id(index), randomText(random)));
        }
        return documents;
    }

    /** Returns the id of the document generated at a position. */
    static String id(int index) {
        return ID_PREFIX + index;
    }

    /** Returns a random text drawn from the same vocabulary as the documents. */
    static String randomText(Random random) {
        StringBuilder text = new StringBuilder();
        for (int word = 0; word < WORDS_PER_DOCUMENT; word++) {
            text.append(WORD_PREFIX).append(random.nextInt(VOCABULARY_SIZE)).append(' ');
        }
        return text.toString().strip();
    }
}
