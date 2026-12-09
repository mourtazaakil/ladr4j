/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.bench;

import io.github.mourtazaakil.ladr4j.cli.Messages;
import io.github.mourtazaakil.ladr4j.cli.option.RetrieverStrategy;
import io.github.mourtazaakil.ladr4j.core.corpus.VectorIndex;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The corpora {@code bench} builds from the same vectors, so that each method runs on the corpus that holds what it
 * needs and pays for nothing else: LADR does not pay for HNSW, and HNSW does not pay for the neighbor graph. Comparing
 * the cost of building and storing each corpus is part of the comparison.
 */
enum BenchCorpus {

    /**
     * Flat vectors and the neighbor graph: serves BM25, exact dense search and the LADR retrievers. Its directory name
     * carries the graph degree, which determines the content of the graph.
     */
    DEFAULT(VectorIndex.NEIGHBOR_GRAPH, "graph", true),

    /** Lucene's HNSW graph and no neighbor graph: serves the HNSW dense and the RRF hybrid retrievers. */
    HNSW(VectorIndex.HNSW, "hnsw", false);

    private static final String NAME_SEPARATOR = "-";

    /** The prefix of the bundle keys of the labels, which end with the lowercase enum name. */
    private static final String LABEL_KEY_PREFIX = "bench.corpus.";

    private final VectorIndex index;
    private final String indexName;
    private final boolean namedByDegree;

    BenchCorpus(VectorIndex index, String indexName, boolean namedByDegree) {
        this.index = index;
        this.indexName = indexName;
        this.namedByDegree = namedByDegree;
    }

    /** Returns the name under which reports present this corpus. */
    String label() {
        return Messages.get(LABEL_KEY_PREFIX + name().toLowerCase(Locale.ROOT));
    }

    /** Returns the one vector index this corpus maintains. */
    VectorIndex index() {
        return index;
    }

    /**
     * Returns the directory name of this corpus, built from the name of what it indexes so that the two corpora of a run
     * never collide.
     *
     * @param stem what the content depends on, such as the dataset and the model
     * @param graphDegree the neighbors per document, which only the corpus with a neighbor graph depends on
     */
    String directoryName(String stem, int graphDegree) {
        return namedByDegree
                ? String.join(NAME_SEPARATOR, stem, Integer.toString(graphDegree), indexName)
                : String.join(NAME_SEPARATOR, stem, indexName);
    }

    /**
     * Returns what a map holds for this corpus.
     *
     * @throws IllegalStateException if the map holds nothing for it
     */
    <T> T in(Map<BenchCorpus, T> byCorpus) {
        T value = byCorpus.get(this);
        if (value == null) {
            throw new IllegalStateException(Messages.format("error.corpus-unregistered", label()));
        }
        return value;
    }

    /** Returns the corpus a strategy runs on: the one with the vector index it needs, the default one if it needs none. */
    static BenchCorpus of(RetrieverStrategy strategy) {
        return switch (strategy) {
            case HNSW_DENSE, RRF_HYBRID -> HNSW;
            case BM25, EXACT_DENSE, PROACTIVE_LADR, ADAPTIVE_LADR -> DEFAULT;
        };
    }

    /**
     * Returns the corpora that some strategies need, so that a run of a few methods opens nothing else: a corpus is
     * held on the heap and in the page cache, and the other methods must not compete with the one measured for them.
     */
    static Set<BenchCorpus> needed(Set<RetrieverStrategy> strategies) {
        Set<BenchCorpus> needed = EnumSet.noneOf(BenchCorpus.class);
        strategies.forEach(strategy -> needed.add(of(strategy)));
        return needed;
    }
}
