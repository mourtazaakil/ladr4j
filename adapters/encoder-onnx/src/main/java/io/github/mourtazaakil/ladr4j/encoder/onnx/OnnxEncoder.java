/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.core.internal.util.Arguments;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.Embeddings;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.Inference;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.ModelFiles;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * Encodes text locally, on the CPU, with a Hugging Face sentence-embedding model run by ONNX Runtime.
 *
 * <p>A text gets its prefix, is tokenized with the model's {@value #TOKENIZER_FILE_NAME}, truncated to
 * {@link Config#maxTokens()}, run through the model, pooled and optionally normalized. The model is an ONNX export with
 * the inputs {@code input_ids}, {@code attention_mask} and optionally {@code token_type_ids}, whose first output is a
 * {@code float [batch, tokens, dimension]} tensor.
 *
 * <p>Thread-safe; must not be closed while another thread is encoding.
 */
public final class OnnxEncoder implements Encoder, AutoCloseable {

    /** Name of the ONNX file that {@link #open(Path, Config)} reads from the model directory. */
    public static final String MODEL_FILE_NAME = "model.onnx";

    /** Name of the tokenizer definition that {@link #open(Path, Config)} reads from the model directory. */
    public static final String TOKENIZER_FILE_NAME = "tokenizer.json";

    private final Inference inference;
    private final Config config;
    private final int dimension;

    private OnnxEncoder(Inference inference, Config config) {
        this.inference = inference;
        this.config = config;
        this.dimension = inference.dimension();
    }

    /**
     * How an {@link OnnxEncoder} turns text into vectors.
     *
     * @param pooling how the vectors of the tokens of a text are combined
     * @param normalize whether vectors are scaled to unit length
     * @param queryPrefix the text put in front of every query; empty for none
     * @param passagePrefix the text put in front of every passage; empty for none
     * @param maxTokens the number of tokens, special tokens included, after which a text is truncated; positive
     * @param batchSize the number of passages run through the model at once; positive, larger is faster but uses more
     *     memory
     * @param similarity the function that compares the vectors; {@link VectorSimilarityFunction#DOT_PRODUCT} when
     *     {@code normalize} is {@code true}
     */
    public record Config(
            Pooling pooling,
            boolean normalize,
            String queryPrefix,
            String passagePrefix,
            int maxTokens,
            int batchSize,
            VectorSimilarityFunction similarity) {

        /**
         * Creates a configuration.
         *
         * @throws NullPointerException if an argument is {@code null}
         * @throws IllegalArgumentException if {@code maxTokens} or {@code batchSize} is not strictly positive
         */
        public Config {
            Objects.requireNonNull(pooling, "pooling");
            Objects.requireNonNull(queryPrefix, "queryPrefix");
            Objects.requireNonNull(passagePrefix, "passagePrefix");
            Arguments.requirePositive(maxTokens, "maxTokens");
            Arguments.requirePositive(batchSize, "batchSize");
            Objects.requireNonNull(similarity, "similarity");
        }

        /**
         * Returns a copy with another {@code pooling}.
         *
         * @param pooling the new value
         * @return the copy
         */
        public Config withPooling(Pooling pooling) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy with another {@code normalize}.
         *
         * @param normalize the new value
         * @return the copy
         */
        public Config withNormalize(boolean normalize) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy with another {@code queryPrefix}.
         *
         * @param queryPrefix the new value
         * @return the copy
         */
        public Config withQueryPrefix(String queryPrefix) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy with another {@code passagePrefix}.
         *
         * @param passagePrefix the new value
         * @return the copy
         */
        public Config withPassagePrefix(String passagePrefix) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy with another {@code maxTokens}.
         *
         * @param maxTokens the new value
         * @return the copy
         */
        public Config withMaxTokens(int maxTokens) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy with another {@code batchSize}.
         *
         * @param batchSize the new value
         * @return the copy
         */
        public Config withBatchSize(int batchSize) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy with another {@code similarity}.
         *
         * @param similarity the new value
         * @return the copy
         */
        public Config withSimilarity(VectorSimilarityFunction similarity) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }
    }

    /**
     * Opens a model stored in a local directory.
     *
     * @param modelDirectory a directory that contains {@value #MODEL_FILE_NAME} and {@value #TOKENIZER_FILE_NAME}
     * @param config how to turn text into vectors
     * @return an encoder, to close after use
     * @throws NullPointerException if an argument is {@code null}
     * @throws UncheckedIOException if a file is missing or cannot be read
     * @throws IllegalArgumentException if the model's inputs or output are not those described above
     * @throws IllegalStateException if ONNX Runtime rejects the model
     */
    public static OnnxEncoder open(Path modelDirectory, Config config) {
        Objects.requireNonNull(modelDirectory, "modelDirectory");
        Objects.requireNonNull(config, "config");
        Path modelFile = requireFile(modelDirectory.resolve(MODEL_FILE_NAME));
        Path tokenizerFile = requireFile(modelDirectory.resolve(TOKENIZER_FILE_NAME));
        return new OnnxEncoder(Inference.open(modelFile, tokenizerFile, config.maxTokens()), config);
    }

    /**
     * Opens a {@linkplain Model preset} from the default cache, {@code ~/.cache/ladr4j/models}.
     *
     * @param model the preset to open
     * @return an encoder configured with {@link Model#config()}, to close after use
     * @see #open(Model, Path)
     */
    public static OnnxEncoder open(Model model) {
        return open(model, ModelFiles.defaultCacheDirectory());
    }

    /**
     * Opens a {@linkplain Model preset} from a cache directory, downloading its missing files first.
     *
     * <p>Files live under {@code <cacheDirectory>/<repository>/<revision>} and are moved into place only once their
     * SHA-256 matches the preset's, so concurrent processes can share the cache.
     *
     * @param model the preset to open
     * @param cacheDirectory the directory that holds downloaded models; created if absent
     * @return an encoder configured with {@link Model#config()}, to close after use
     * @throws UncheckedIOException if a download or a file operation fails, or a checksum does not match
     */
    public static OnnxEncoder open(Model model, Path cacheDirectory) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(cacheDirectory, "cacheDirectory");
        return open(ModelFiles.directory(model, cacheDirectory), model.config());
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public VectorSimilarityFunction similarity() {
        return config.similarity();
    }

    /**
     * Encodes a search query with {@link Config#queryPrefix()} in front of it.
     *
     * @param query the text of the query, not blank
     * @return the vector of the query
     * @throws IllegalArgumentException if {@code query} is blank
     * @throws IllegalStateException if the encoder is closed or inference fails
     */
    @Override
    public float[] encodeQuery(String query) {
        Arguments.requireNonBlank(query, "query");
        return encodeBatch(List.of(query), config.queryPrefix()).getFirst();
    }

    /**
     * Encodes passages with {@link Config#passagePrefix()} in front of each, in batches of {@link Config#batchSize()}.
     *
     * @param passages the texts to encode, none blank
     * @return one vector per passage, in the same order; an immutable list
     * @throws IllegalArgumentException if a passage is blank
     * @throws IllegalStateException if the encoder is closed or inference fails
     */
    @Override
    public List<float[]> encodePassages(List<String> passages) {
        Objects.requireNonNull(passages, "passages");
        int index = 0;
        for (String passage : passages) {
            Arguments.requireNonBlank(passage, "passages[" + index++ + "]");
        }
        int count = passages.size();
        List<float[]> vectors = new ArrayList<>(count);
        for (int start = 0; start < count; start += config.batchSize()) {
            int end = Math.min(start + config.batchSize(), count);
            vectors.addAll(encodeBatch(passages.subList(start, end), config.passagePrefix()));
        }
        return List.copyOf(vectors);
    }

    /**
     * Releases the ONNX Runtime session and the tokenizer; closing a closed encoder has no effect.
     */
    @Override
    public void close() {
        inference.close();
    }

    private List<float[]> encodeBatch(List<String> texts, String prefix) {
        float[][] vectors = inference.run(texts.stream().map(prefix::concat).toArray(String[]::new), config.pooling());
        for (float[] vector : vectors) {
            if (vector.length != dimension) {
                throw new IllegalStateException(
                        "the model produced dimension " + vector.length + ", expected " + dimension);
            }
            if (config.normalize()) {
                Embeddings.normalize(vector);
            }
        }
        return Arrays.asList(vectors);
    }

    private static Path requireFile(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new UncheckedIOException(new NoSuchFileException(file.toString()));
        }
        return file;
    }
}
