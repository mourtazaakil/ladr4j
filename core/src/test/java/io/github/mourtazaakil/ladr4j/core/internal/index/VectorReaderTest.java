/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.core.internal.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.mourtazaakil.ladr4j.core.corpus.Corpus;
import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import io.github.mourtazaakil.ladr4j.core.internal.corpus.CorpusAccess;
import io.github.mourtazaakil.ladr4j.core.testing.Corpora;
import io.github.mourtazaakil.ladr4j.core.testing.HashingEncoder;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VectorReaderTest {

    private static final int DIMENSION = 64;
    private static final long SEED = 7;
    // Bulk and single scoring may sum in a different order where Lucene vectorizes (seen on JDK 25 in CI).
    private static final float SCORE_TOLERANCE = 1e-5f;
    private static final int SEGMENT_SIZE = 20;
    private static final int DELETED_POSITION = 5;

    @TempDir
    Path path;

    @Test
    void bulkScoresMatchOneByOneScoresAcrossSegmentsAndDeletions() {
        List<Document> documents = Corpora.randomDocuments(3 * SEGMENT_SIZE, SEED);
        try (Corpus corpus = Corpus.open(path, Corpus.Config.of(new HashingEncoder(DIMENSION)))) {
            for (int start = 0; start < documents.size(); start += SEGMENT_SIZE) {
                corpus.add(documents.subList(start, start + SEGMENT_SIZE));
                corpus.commit();
            }
            corpus.delete(List.of(Corpora.id(DELETED_POSITION)));
            int unknownOrdinal = documents.size() + 1;

            CorpusAccess.store(corpus).read(snapshot -> {
                VectorReader reader = snapshot.vectorReader();
                float[] target = Objects.requireNonNull(reader.copy(SEGMENT_SIZE));
                int[] ordinals = new int[snapshot.ordinalCount() + 1];
                for (int index = 0; index < ordinals.length - 1; index++) {
                    ordinals[index] = ordinals.length - 2 - index;
                }
                ordinals[ordinals.length - 1] = unknownOrdinal;
                float[] bulk = new float[ordinals.length];

                reader.bulkScorer(target).score(ordinals, ordinals.length, bulk);

                assertThat(snapshot.reader().leaves()).hasSizeGreaterThan(1);
                for (int index = 0; index < ordinals.length; index++) {
                    assertThat(bulk[index]).isCloseTo(reader.score(ordinals[index], target), within(SCORE_TOLERANCE));
                }
                assertThat(bulk[ordinals.length - 1]).isEqualTo(VectorReader.NO_SCORE);
                assertThat(bulk[ordinals.length - 2 - DELETED_POSITION]).isEqualTo(VectorReader.NO_SCORE);
                return true;
            });
        }
    }
}
