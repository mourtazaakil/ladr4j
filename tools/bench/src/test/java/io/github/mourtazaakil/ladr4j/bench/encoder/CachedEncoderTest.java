/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.encoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CachedEncoderTest {

    private static final String ENCODER_ID = "fake";
    private static final int DIMENSION = 4;
    private static final int MANY = 40_000;
    private static final int THREADS = 8;
    private static final List<String> TEXTS = List.of("alpha", "beta", "gamma", "alpha");

    @TempDir
    Path directory;

    @Test
    void returnsTheDelegateVectorsInOrderAndEncodesEachTextOnce() {
        FakeEncoder delegate = new FakeEncoder(DIMENSION);
        try (CachedEncoder cache = CachedEncoder.open(delegate, directory.resolve("v.vectors"), ENCODER_ID)) {
            List<float[]> vectors = cache.encodePassages(TEXTS);

            assertThat(vectors).hasSameSizeAs(TEXTS);
            for (int i = 0; i < TEXTS.size(); i++) {
                assertThat(vectors.get(i)).isEqualTo(FakeEncoder.vector(TEXTS.get(i), DIMENSION, false));
            }
            assertThat(delegate.batchCalls).isEqualTo(1);
            assertThat(cache.computedVectors()).isEqualTo(3);

            cache.encodePassages(TEXTS);
            assertThat(delegate.batchCalls).isEqualTo(1);
        }
    }

    @Test
    void servesFromTheFileWithoutCallingTheDelegateAfterReopening() {
        Path file = directory.resolve("v.vectors");
        try (CachedEncoder cache = CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID)) {
            cache.encodePassages(TEXTS);
            cache.encodeQuery("alpha");
        }
        FakeEncoder untouched = new FakeEncoder(DIMENSION);
        try (CachedEncoder cache = CachedEncoder.open(untouched, file, ENCODER_ID)) {
            List<float[]> vectors = cache.encodePassages(TEXTS);

            assertThat(vectors.get(1)).isEqualTo(FakeEncoder.vector("beta", DIMENSION, false));
            assertThat(cache.encodeQuery("alpha")).isEqualTo(FakeEncoder.vector("alpha", DIMENSION, true));
            assertThat(untouched.batchCalls).isZero();
            assertThat(untouched.queryCalls).isZero();
            assertThat(cache.computedVectors()).isZero();
        }
    }

    @Test
    void keepsTheVectorsOfAQueryAndOfAPassageWithTheSameTextApart() {
        try (CachedEncoder cache =
                CachedEncoder.open(new FakeEncoder(DIMENSION), directory.resolve("v.vectors"), ENCODER_ID)) {
            float[] passage = cache.encodePassages(List.of("alpha")).get(0);
            float[] query = cache.encodeQuery("alpha");

            assertThat(query).isNotEqualTo(passage);
        }
    }

    @Test
    void returnsCopiesThatTheCallerMayModify() {
        try (CachedEncoder cache =
                CachedEncoder.open(new FakeEncoder(DIMENSION), directory.resolve("v.vectors"), ENCODER_ID)) {
            cache.encodePassages(List.of("alpha")).get(0)[0] = Float.NaN;

            assertThat(cache.encodePassages(List.of("alpha")).get(0))
                    .isEqualTo(FakeEncoder.vector("alpha", DIMENSION, false));
        }
    }

    @Test
    void rejectsAFileWrittenForAnotherEncoderIdentifierOrDimension() {
        Path file = directory.resolve("v.vectors");
        CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID).close();

        assertThatThrownBy(() -> CachedEncoder.open(new FakeEncoder(DIMENSION), file, "other"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("other");
        assertThatThrownBy(() -> CachedEncoder.open(new FakeEncoder(DIMENSION + 1), file, ENCODER_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("dimension");
    }

    @Test
    void ignoresAPartialTrailingEntryAndKeepsAppendingAfterIt() throws IOException {
        Path file = directory.resolve("v.vectors");
        try (CachedEncoder cache = CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID)) {
            cache.encodePassages(List.of("alpha", "beta"));
        }
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.truncate(channel.size() - 1);
        }
        FakeEncoder delegate = new FakeEncoder(DIMENSION);
        try (CachedEncoder cache = CachedEncoder.open(delegate, file, ENCODER_ID)) {
            List<float[]> vectors = cache.encodePassages(List.of("alpha", "beta", "gamma"));

            assertThat(cache.computedVectors()).isEqualTo(2);
            for (int i = 0; i < vectors.size(); i++) {
                assertThat(vectors.get(i))
                        .isEqualTo(FakeEncoder.vector(
                                List.of("alpha", "beta", "gamma").get(i), DIMENSION, false));
            }
        }
        FakeEncoder second = new FakeEncoder(DIMENSION);
        try (CachedEncoder cache = CachedEncoder.open(second, file, ENCODER_ID)) {
            cache.encodePassages(List.of("alpha", "beta", "gamma"));

            assertThat(second.batchCalls).isZero();
        }
    }

    @Test
    void doesNotOpenTheEncoderWhenTheFileHoldsEveryVector() {
        Path file = directory.resolve("v.vectors");
        try (CachedEncoder cache = CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID)) {
            cache.encodePassages(TEXTS);
            cache.encodeQuery("alpha");
        }
        int[] opened = {0};

        try (CachedEncoder cache = CachedEncoder.openLazily(
                () -> {
                    opened[0]++;
                    return new FakeEncoder(DIMENSION);
                },
                file,
                ENCODER_ID)) {
            assertThat(cache.dimension()).isEqualTo(DIMENSION);
            assertThat(cache.similarity()).isEqualTo(VectorSimilarityFunction.DOT_PRODUCT);
            assertThat(cache.encodePassages(TEXTS)).hasSameSizeAs(TEXTS);
            assertThat(cache.encodeQuery("alpha")).isEqualTo(FakeEncoder.vector("alpha", DIMENSION, true));
        }

        assertThat(opened[0]).isZero();
    }

    @Test
    void opensTheEncoderOnceForTheFirstMissingVectorAndClosesItWithTheCache() {
        Path file = directory.resolve("v.vectors");
        CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID).close();
        List<FakeEncoder> opened = new ArrayList<>();

        try (CachedEncoder cache = CachedEncoder.openLazily(
                () -> {
                    FakeEncoder encoder = new FakeEncoder(DIMENSION);
                    opened.add(encoder);
                    return encoder;
                },
                file,
                ENCODER_ID)) {
            assertThat(opened).isEmpty();
            cache.encodePassages(List.of("alpha"));
            cache.encodePassages(List.of("beta"));

            assertThat(opened).hasSize(1);
            assertThat(opened.get(0).batchCalls).isEqualTo(2);
            assertThat(opened.get(0).closed).isFalse();
        }

        assertThat(opened.get(0).closed).isTrue();
    }

    @Test
    void rejectsALazilyOpenedEncoderOfAnotherDimensionWhenItIsFirstNeeded() {
        Path file = directory.resolve("v.vectors");
        CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID).close();

        List<FakeEncoder> opened = new ArrayList<>();
        try (CachedEncoder cache = CachedEncoder.openLazily(
                () -> {
                    FakeEncoder encoder = new FakeEncoder(DIMENSION + 1);
                    opened.add(encoder);
                    return encoder;
                },
                file,
                ENCODER_ID)) {
            assertThatThrownBy(() -> cache.encodePassages(List.of("alpha")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("dimension");
        }
        assertThat(opened)
                .singleElement()
                .satisfies(encoder -> assertThat(encoder.closed).isTrue());
    }

    @Test
    void appendsMoreThanOneWriteChunkAndServesThemAllAfterReopening() {
        Path file = directory.resolve("v.vectors");
        List<String> texts = IntStream.range(0, MANY).mapToObj(i -> "text " + i).toList();
        try (CachedEncoder cache = CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID)) {
            cache.encodePassages(texts);
        }
        FakeEncoder untouched = new FakeEncoder(DIMENSION);
        try (CachedEncoder cache = CachedEncoder.open(untouched, file, ENCODER_ID)) {
            List<float[]> vectors = cache.encodePassages(texts);

            assertThat(vectors.get(MANY - 1)).isEqualTo(FakeEncoder.vector("text " + (MANY - 1), DIMENSION, false));
            assertThat(untouched.batchCalls).isZero();
        }
    }

    @Test
    void serializesConcurrentCallsAndEncodesEachTextOnce() throws Exception {
        List<String> texts = IntStream.range(0, 200).mapToObj(i -> "text " + i).toList();
        FakeEncoder delegate = new FakeEncoder(DIMENSION);
        try (CachedEncoder cache = CachedEncoder.open(delegate, directory.resolve("v.vectors"), ENCODER_ID);
                ExecutorService threads = Executors.newFixedThreadPool(THREADS)) {
            List<Callable<List<float[]>>> calls = IntStream.range(0, THREADS)
                    .<Callable<List<float[]>>>mapToObj(thread -> () -> cache.encodePassages(rotated(texts, thread)))
                    .toList();
            for (Future<List<float[]>> result : threads.invokeAll(calls)) {
                assertThat(result.get()).hasSameSizeAs(texts);
            }

            assertThat(cache.computedVectors()).isEqualTo(texts.size());
            assertThat(cache.encodePassages(texts).get(7)).isEqualTo(FakeEncoder.vector("text 7", DIMENSION, false));
        }
    }

    @Test
    void closingTwiceDoesNothing() {
        CachedEncoder cache =
                CachedEncoder.open(new FakeEncoder(DIMENSION), directory.resolve("v.vectors"), ENCODER_ID);
        cache.close();

        assertThatCode(cache::close).doesNotThrowAnyException();
    }

    @Test
    void rejectsAHeaderWithAnImplausibleDimensionNamingIt() throws IOException {
        Path file = directory.resolve("v.vectors");
        CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID).close();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.write(
                    ByteBuffer.allocate(Integer.BYTES).putInt(Integer.MAX_VALUE).flip(), 2L * Integer.BYTES);
        }

        assertThatThrownBy(() -> CachedEncoder.open(new FakeEncoder(DIMENSION), file, ENCODER_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(Integer.toString(Integer.MAX_VALUE));
    }

    private static List<String> rotated(List<String> texts, int shift) {
        List<String> rotated = new ArrayList<>(texts);
        Collections.rotate(rotated, shift * 17);
        return rotated;
    }

    /** Derives each vector from the bytes of the hash of the text: equal texts give equal vectors, and with a dimension of
     * at least four, texts of different hashes give different vectors. */
    private static final class FakeEncoder implements Encoder, AutoCloseable {

        private final int dimension;
        boolean closed;
        int batchCalls;
        int queryCalls;

        FakeEncoder(int dimension) {
            this.dimension = dimension;
        }

        static float[] vector(String text, int dimension, boolean query) {
            float[] vector = new float[dimension];
            for (int i = 0; i < dimension; i++) {
                vector[i] = ((text.hashCode() >>> (Byte.SIZE * (i % Integer.BYTES))) & 0xff) + (query ? 0.5f : 0f);
            }
            return vector;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public int dimension() {
            return dimension;
        }

        @Override
        public VectorSimilarityFunction similarity() {
            return VectorSimilarityFunction.DOT_PRODUCT;
        }

        @Override
        public float[] encodeQuery(String query) {
            queryCalls++;
            return vector(query, dimension, true);
        }

        @Override
        public List<float[]> encodePassages(List<String> passages) {
            batchCalls++;
            List<float[]> vectors = new ArrayList<>();
            passages.forEach(passage -> vectors.add(vector(passage, dimension, false)));
            return vectors;
        }
    }
}
