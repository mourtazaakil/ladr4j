/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.internal.graph.NeighborGraph;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.Fields;
import io.github.mourtazaakil.ladr4j.core.internal.lucene.LuceneDocuments;
import java.io.IOException;
import java.util.Arrays;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.KnnVectorValues;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.util.Bits;

/**
 * A point-in-time view of a corpus: a Lucene reader, the mapping between document ordinals and Lucene document ids, and
 * the neighbor graph.
 *
 * <p>The mapping is built when the snapshot is created, in time linear in the number of documents, and takes sixteen
 * bytes per document. A snapshot is immutable and thread-safe; the neighbor graph it refers to is shared with the
 * writer, which only ever replaces whole neighbor lists.
 */
public final class Snapshot {

    /** Value returned for an ordinal or document id that has no counterpart in this snapshot. */
    public static final int ABSENT = -1;

    private final DirectoryReader reader;
    private final IndexSearcher searcher;
    private final NeighborGraph graph;
    private final VectorSimilarityFunction similarity;
    private final int[] docToOrdinal;
    private final int[] ordinalToDoc;
    private final int[] docToVectorIndex;
    private final int[] docToLeaf;

    private Snapshot(
            DirectoryReader reader,
            NeighborGraph graph,
            VectorSimilarityFunction similarity,
            int[] docToOrdinal,
            int[] ordinalToDoc,
            int[] docToVectorIndex,
            int[] docToLeaf) {
        this.reader = reader;
        this.searcher = new IndexSearcher(reader);
        this.graph = graph;
        this.similarity = similarity;
        this.docToOrdinal = docToOrdinal;
        this.ordinalToDoc = ordinalToDoc;
        this.docToVectorIndex = docToVectorIndex;
        this.docToLeaf = docToLeaf;
    }

    /**
     * Creates a snapshot of a reader. The snapshot takes ownership of the reader's reference.
     *
     * @param reader the reader
     * @param graph the neighbor graph of the corpus
     * @param similarity the function that compares the vectors of the corpus
     * @param ordinalCount the number of ordinals assigned so far
     * @return the snapshot
     * @throws IOException if the reader cannot be read
     */
    public static Snapshot of(
            DirectoryReader reader, NeighborGraph graph, VectorSimilarityFunction similarity, int ordinalCount)
            throws IOException {
        try {
            int maxDoc = reader.maxDoc();
            int[] docToOrdinal = filled(maxDoc);
            int[] ordinalToDoc = filled(ordinalCount);
            int[] docToVectorIndex = filled(maxDoc);
            int[] docToLeaf = new int[maxDoc];
            for (LeafReaderContext leaf : reader.leaves()) {
                mapOrdinals(leaf, docToOrdinal, ordinalToDoc);
                mapVectors(leaf, docToVectorIndex);
                Arrays.fill(
                        docToLeaf, leaf.docBase, leaf.docBase + leaf.reader().maxDoc(), leaf.ord);
            }
            return new Snapshot(reader, graph, similarity, docToOrdinal, ordinalToDoc, docToVectorIndex, docToLeaf);
        } catch (Throwable failure) {
            reader.decRef(); // The snapshot owns the reference: nothing else would release it.
            throw failure;
        }
    }

    /**
     * Returns the Lucene reader of this snapshot.
     *
     * @return the reader
     */
    public DirectoryReader reader() {
        return reader;
    }

    /**
     * Returns a searcher over this snapshot.
     *
     * @return the searcher
     */
    public IndexSearcher searcher() {
        return searcher;
    }

    /**
     * Returns the neighbor graph.
     *
     * @return the graph
     */
    public NeighborGraph graph() {
        return graph;
    }

    /**
     * Returns the function that compares vectors.
     *
     * @return the similarity function
     */
    public VectorSimilarityFunction similarity() {
        return similarity;
    }

    /**
     * Returns the number of ordinals this snapshot knows: every live document has an ordinal below it.
     *
     * @return the number of ordinals
     */
    public int ordinalCount() {
        return ordinalToDoc.length;
    }

    /**
     * Returns the ordinal of a live document.
     *
     * @param doc the Lucene document id
     * @return its ordinal, or {@link #ABSENT} if the document is deleted
     */
    public int ordinal(int doc) {
        return docToOrdinal[doc];
    }

    /**
     * Returns the Lucene document id of an ordinal.
     *
     * @param ordinal the ordinal
     * @return the document id, or {@link #ABSENT} if the ordinal is unknown or its document is deleted
     */
    public int doc(int ordinal) {
        return ordinal >= 0 && ordinal < ordinalToDoc.length ? ordinalToDoc[ordinal] : ABSENT;
    }

    /**
     * Returns the index of a document's vector within the vector values of its segment.
     *
     * @param doc the Lucene document id
     * @return the vector index, local to the document's segment
     */
    int vectorIndex(int doc) {
        return docToVectorIndex[doc];
    }

    /**
     * Returns the position of a document's segment among the leaves of the reader.
     *
     * @param doc the Lucene document id
     * @return the leaf index
     */
    int leafIndex(int doc) {
        return docToLeaf[doc];
    }

    /**
     * Opens a reader of the vectors of this snapshot, for one thread.
     *
     * @return the vector reader
     * @throws IOException if the vectors cannot be read
     */
    public VectorReader vectorReader() throws IOException {
        return VectorReader.of(this);
    }

    /**
     * Loads the stored fields of several documents.
     *
     * <p>The documents are read in increasing document id order through a single {@link StoredFields} instance, so that
     * documents sharing a compressed block of the stored fields decompress it only once. The result is in the order of
     * the argument, whatever the order in which the documents were read.
     *
     * @param docs the Lucene document ids, in any order
     * @return the documents, the i-th being the document {@code docs[i]}
     * @throws IOException if a document cannot be read
     */
    public Document[] documents(int[] docs) throws IOException {
        long[] readOrder = new long[docs.length];
        for (int position = 0; position < docs.length; position++) {
            readOrder[position] = ((long) docs[position] << Integer.SIZE) | position;
        }
        Arrays.sort(readOrder);
        StoredFields storedFields = reader.storedFields();
        Document[] documents = new Document[docs.length];
        for (long entry : readOrder) {
            int position = (int) entry;
            documents[position] = LuceneDocuments.fromLucene(storedFields.document((int) (entry >>> Integer.SIZE)));
        }
        return documents;
    }

    private static void mapOrdinals(LeafReaderContext leaf, int[] docToOrdinal, int[] ordinalToDoc) throws IOException {
        LeafReader leafReader = leaf.reader();
        NumericDocValues ordinals = leafReader.getNumericDocValues(Fields.ORDINAL);
        if (ordinals == null) {
            return;
        }
        Bits liveDocs = leafReader.getLiveDocs();
        for (int doc = ordinals.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = ordinals.nextDoc()) {
            if (liveDocs == null || liveDocs.get(doc)) {
                int ordinal = Math.toIntExact(ordinals.longValue());
                int globalDoc = leaf.docBase + doc;
                docToOrdinal[globalDoc] = ordinal;
                if (ordinal < ordinalToDoc.length) {
                    ordinalToDoc[ordinal] = globalDoc;
                }
            }
        }
    }

    private static void mapVectors(LeafReaderContext leaf, int[] docToVectorIndex) throws IOException {
        FloatVectorValues vectors = leaf.reader().getFloatVectorValues(Fields.VECTOR);
        if (vectors == null) {
            return;
        }
        KnnVectorValues.DocIndexIterator iterator = vectors.iterator();
        for (int doc = iterator.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = iterator.nextDoc()) {
            docToVectorIndex[leaf.docBase + doc] = iterator.index();
        }
    }

    private static int[] filled(int length) {
        int[] array = new int[length];
        Arrays.fill(array, ABSENT);
        return array;
    }
}
