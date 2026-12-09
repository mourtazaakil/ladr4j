/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.lucene;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.util.HashMap;
import java.util.Map;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.index.VectorSimilarityFunction;

/** Converts between corpus {@link Document}s and Lucene documents. */
public final class LuceneDocuments {

    private LuceneDocuments() {}

    /**
     * Builds the Lucene document that stores a corpus document.
     *
     * @param document the corpus document
     * @param ordinal its ordinal
     * @param vector its vector
     * @param similarity the similarity function of the corpus
     * @return the Lucene document
     */
    public static org.apache.lucene.document.Document toLucene(
            Document document, int ordinal, float[] vector, VectorSimilarityFunction similarity) {
        var lucene = new org.apache.lucene.document.Document();
        lucene.add(new StringField(Fields.ID, document.id(), Field.Store.YES));
        lucene.add(new TextField(Fields.TEXT, document.text(), Field.Store.YES));
        lucene.add(new NumericDocValuesField(Fields.ORDINAL, ordinal));
        lucene.add(new KnnFloatVectorField(Fields.VECTOR, vector, similarity));
        document.metadata()
                .forEach((key, value) -> lucene.add(new StringField(Fields.metadata(key), value, Field.Store.YES)));
        return lucene;
    }

    /**
     * Rebuilds a corpus document from the stored fields of a Lucene document.
     *
     * @param lucene the stored fields of the Lucene document
     * @return the corpus document
     * @throws IllegalStateException if the id or the text is missing
     */
    public static Document fromLucene(org.apache.lucene.document.Document lucene) {
        Map<String, String> metadata = new HashMap<>();
        for (IndexableField field : lucene.getFields()) {
            String value = field.stringValue();
            if (field.name().startsWith(Fields.METADATA_PREFIX) && value != null) {
                metadata.put(field.name().substring(Fields.METADATA_PREFIX.length()), value);
            }
        }
        return Document.of(required(lucene, Fields.ID), required(lucene, Fields.TEXT), metadata);
    }

    private static String required(org.apache.lucene.document.Document lucene, String field) {
        String value = lucene.get(field);
        if (value == null) {
            throw new IllegalStateException("stored document has no field '" + field + "'");
        }
        return value;
    }
}
