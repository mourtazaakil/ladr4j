/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx;

import io.github.mourtazaakil.ladr4j.core.corpus.Encoder;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.Arguments;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.Embeddings;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.Inference;
import io.github.mourtazaakil.ladr4j.encoder.onnx.internal.ModelFiles;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.index.VectorSimilarityFunction;

/**
 * Encodes text with a Hugging Face sentence-embedding model that runs locally, on the CPU, with ONNX Runtime.
 *
 * <p>The tokenizer is the Hugging Face {@code tokenizers} library, read from the model's {@code tokenizer.json}. A text
 * is prefixed (see {@link Config#queryPrefix()} and {@link Config#passagePrefix()}), tokenized, truncated to
 * {@link Config#maxTokens()}, padded to the longest text of its batch, run through the model, pooled
 * ({@link Config#pooling()}) and optionally normalized to unit length ({@link Config#normalize()}).
 *
 * <p>The model must be an ONNX export whose first output holds one vector per token, shaped {@code [batch, tokens,
 * dimension]} with {@code float} elements, and whose inputs are {@code input_ids}, {@code attention_mask} and, if it
 * declares it, {@code token_type_ids}.
 *
 * <p>Models come from a local directory ({@link #open(Path, Config)}) or from a {@link Model} preset, which is
 * downloaded once, verified and cached ({@link #open(Model, Path)}).
 *
 * <h2>Thread-safety</h2>
 *
 * <p>An encoder is safe for concurrent use by any number of threads. ONNX Runtime documents {@code OrtSession.run} as
 * thread-safe. The DJL {@code HuggingFaceTokenizer} is not documented as thread-safe, but its source shows that its
 * truncation and padding settings are written only while it is constructed, and that encoding only reads them and calls
 * the native tokenizer through a read-only handle, which the Rust {@code tokenizers} library supports from several
 * threads. The encoder therefore does not synchronize. {@link #close()} must not be called while another thread is
 * encoding.
 *
 * <p>An encoder holds native resources and must be closed.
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
     * @param maxTokens the number of tokens, special tokens included, after which a text is truncated; strictly
     *     positive
     * @param batchSize the number of passages run through the model at once; strictly positive. Larger batches are
     *     faster but use more memory, and a batch is padded to its longest text
     * @param similarity the function that compares the vectors; {@link VectorSimilarityFunction#DOT_PRODUCT} when
     *     {@code normalize} is {@code true}, as it is then equivalent to cosine similarity and faster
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
         * Returns a copy of this configuration with another pooling.
         *
         * @param pooling how the vectors of the tokens of a text are combined
         * @return the new configuration
         */
        public Config withPooling(Pooling pooling) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy of this configuration that normalizes vectors or not.
         *
         * @param normalize whether vectors are scaled to unit length
         * @return the new configuration
         */
        public Config withNormalize(boolean normalize) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy of this configuration with another query prefix.
         *
         * @param queryPrefix the text put in front of every query; empty for none
         * @return the new configuration
         */
        public Config withQueryPrefix(String queryPrefix) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy of this configuration with another passage prefix.
         *
         * @param passagePrefix the text put in front of every passage; empty for none
         * @return the new configuration
         */
        public Config withPassagePrefix(String passagePrefix) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy of this configuration with another truncation length.
         *
         * @param maxTokens the number of tokens after which a text is truncated; strictly positive
         * @return the new configuration
         */
        public Config withMaxTokens(int maxTokens) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy of this configuration with another batch size.
         *
         * @param batchSize the number of passages run through the model at once; strictly positive
         * @return the new configuration
         */
        public Config withBatchSize(int batchSize) {
            return new Config(pooling, normalize, queryPrefix, passagePrefix, maxTokens, batchSize, similarity);
        }

        /**
         * Returns a copy of this configuration with another similarity function.
         *
         * @param similarity the function that compares the vectors
         * @return the new configuration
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
     * @throws IllegalArgumentException if the model does not have the inputs and output described in the class
     *     documentation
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
     * Opens a {@linkplain Model preset}, downloading it into the default cache if it is not there yet.
     *
     * <p>The default cache is {@code .cache/ladr4j/models} in the user's home directory.
     *
     * @param model the preset to open
     * @return an encoder configured with {@link Model#config()}, to close after use
     * @throws NullPointerException if {@code model} is {@code null}
     * @throws UncheckedIOException if a download or a file operation fails, or a downloaded file does not match the
     *     checksum of the preset
     * @see #open(Model, Path)
     */
    public static OnnxEncoder open(Model model) {
        return open(model, ModelFiles.defaultCacheDirectory());
    }

    /**
     * Opens a {@linkplain Model preset}, downloading it into a cache directory if it is not there yet.
     *
     * <p>The files are stored under {@code <cacheDirectory>/<repository>/<revision>}. A file that is absent is
     * downloaded from the Hugging Face Hub at the pinned revision, to a temporary file in the same directory; once its
     * SHA-256 matches the one recorded in the preset it is moved atomically into place. A file that exists was
     * therefore verified when it was downloaded, and is not downloaded again. Concurrent processes may download the same
     * file; the last one wins, with identical content.
     *
     * @param model the preset to open
     * @param cacheDirectory the directory that holds downloaded models; created if absent
     * @return an encoder configured with {@link Model#config()}, to close after use
     * @throws NullPointerException if an argument is {@code null}
     * @throws UncheckedIOException if a download or a file operation fails, or a downloaded file does not match the
     *     checksum of the preset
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
     * Encodes a search query, after putting {@link Config#queryPrefix()} in front of it.
     *
     * @param query the text of the query, not blank
     * @return the vector of the query, with {@link #dimension()} components
     * @throws NullPointerException if {@code query} is {@code null}
     * @throws IllegalArgumentException if {@code query} is blank
     * @throws IllegalStateException if the encoder is closed or inference fails
     */
    @Override
    public float[] encodeQuery(String query) {
        Arguments.requireNonBlank(query, "query");
        return encodeBatch(new String[] {config.queryPrefix() + query})[0];
    }

    /**
     * Encodes passages, after putting {@link Config#passagePrefix()} in front of each, in batches of
     * {@link Config#batchSize()}.
     *
     * @param passages the texts to encode, none blank
     * @return one vector per passage, in the same order, each with {@link #dimension()} components; an immutable list
     * @throws NullPointerException if {@code passages} or a passage is {@code null}
     * @throws IllegalArgumentException if a passage is blank
     * @throws IllegalStateException if the encoder is closed or inference fails
     */
    @Override
    public List<float[]> encodePassages(List<String> passages) {
        Objects.requireNonNull(passages, "passages");
        int count = passages.size();
        for (int i = 0; i < count; i++) {
            Arguments.requireNonBlank(passages.get(i), "passages[" + i + "]");
        }
        float[][] vectors = new float[count][];
        for (int start = 0; start < count; start += config.batchSize()) {
            int end = Math.min(start + config.batchSize(), count);
            String[] texts = new String[end - start];
            for (int i = start; i < end; i++) {
                texts[i - start] = config.passagePrefix() + passages.get(i);
            }
            float[][] batch = encodeBatch(texts);
            System.arraycopy(batch, 0, vectors, start, batch.length);
        }
        return List.of(vectors);
    }

    /**
     * Releases the ONNX Runtime session and the tokenizer. Closing an encoder that is already closed has no effect.
     * Must not be called while another thread is encoding.
     */
    @Override
    public void close() {
        inference.close();
    }

    private float[][] encodeBatch(String[] texts) {
        Inference.TokenVectors tokens = inference.run(texts);
        if (tokens.dimension() != dimension) {
            throw new IllegalStateException("The model produced vectors of " + tokens.dimension() + " components, but "
                    + dimension + " were expected");
        }
        float[][] vectors = new float[texts.length][];
        for (int item = 0; item < vectors.length; item++) {
            float[] vector = tokens.pool(config.pooling(), item);
            if (config.normalize()) {
                Embeddings.normalize(vector);
            }
            vectors[item] = vector;
        }
        return vectors;
    }

    private static Path requireFile(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new UncheckedIOException(new NoSuchFileException(file.toString()));
        }
        return file;
    }
}
