/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.Term;

/** Remembers the document frequencies of the text field in one immutable snapshot; thread-safe. */
final class DocFreqCache {

    private final IndexReader reader;
    private final ConcurrentHashMap<String, Integer> frequencies = new ConcurrentHashMap<>();

    /**
     * Opens an empty cache.
     *
     * @param reader the reader of the snapshot whose frequencies are cached; it must not change
     */
    DocFreqCache(IndexReader reader) {
        this.reader = reader;
    }

    /**
     * Returns the number of documents, deleted ones included, that contain a term in the text field.
     *
     * @param word the text of the term
     * @return the document frequency of the term, zero if no document has it
     * @throws IOException if the index cannot be read
     */
    int of(String word) throws IOException {
        Integer known = frequencies.get(word);
        if (known != null) {
            return known;
        }
        int frequency = reader.docFreq(new Term(Fields.TEXT, word));
        frequencies.put(word, frequency);
        return frequency;
    }
}
