/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.testing;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Generates reproducible corpora of random texts for tests. */
public final class Corpora {

    private static final int VOCABULARY_SIZE = 500;
    private static final int WORDS_PER_DOCUMENT = 12;
    private static final String WORD_PREFIX = "w";
    private static final String ID_PREFIX = "doc-";
    private static final int PARITY_MODULUS = 2;

    /** Metadata key whose value is {@link #EVEN} or {@link #ODD}, the parity of the document's position. */
    public static final String PARITY = "parity";

    /** Value of {@link #PARITY} for documents at an even position. */
    public static final String EVEN = "even";

    /** Value of {@link #PARITY} for documents at an odd position. */
    public static final String ODD = "odd";

    /** Metadata key whose value is the position of the document modulo {@link #BUCKET_COUNT}, as a string. */
    public static final String BUCKET = "bucket";

    /** Number of distinct values of {@link #BUCKET}. */
    public static final int BUCKET_COUNT = 5;

    private Corpora() {}

    /**
     * Returns {@code count} documents with ids {@code doc-0, doc-1, ...}, texts drawn from a fixed vocabulary, and the
     * metadata {@link #PARITY} and {@link #BUCKET} derived from their position.
     */
    public static List<Document> randomDocuments(int count, long seed) {
        Random random = new Random(seed);
        List<Document> documents = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            documents.add(Document.of(id(index), randomText(random), metadata(index)));
        }
        return documents;
    }

    private static Map<String, String> metadata(int index) {
        return Map.of(PARITY, index % PARITY_MODULUS == 0 ? EVEN : ODD, BUCKET, bucket(index % BUCKET_COUNT));
    }

    /** Returns the value of {@link #BUCKET} for a bucket number. */
    public static String bucket(int number) {
        return Integer.toString(number);
    }

    /** Returns the id of the document generated at a position. */
    public static String id(int index) {
        return ID_PREFIX + index;
    }

    /** Returns a random text drawn from the same vocabulary as the documents. */
    public static String randomText(Random random) {
        StringBuilder text = new StringBuilder();
        for (int word = 0; word < WORDS_PER_DOCUMENT; word++) {
            text.append(WORD_PREFIX).append(random.nextInt(VOCABULARY_SIZE)).append(' ');
        }
        return text.toString().strip();
    }
}
