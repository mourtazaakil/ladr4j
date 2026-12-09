/**
 * Lexically-accelerated dense retrieval (LADR) on Apache Lucene.
 *
 * <p>BM25 finds seed documents, a precomputed graph of nearest neighbors proposes the documents close to those seeds,
 * and only that neighborhood is scored against the query embedding.
 */
@NullMarked
package io.github.mourtazaakil.ladr4j.core;

import org.jspecify.annotations.NullMarked;
