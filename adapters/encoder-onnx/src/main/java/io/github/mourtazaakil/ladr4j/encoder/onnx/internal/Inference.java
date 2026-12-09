/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.encoder.onnx.internal;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import io.github.mourtazaakil.ladr4j.encoder.onnx.Pooling;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Tokenizes texts, runs them through an ONNX Runtime session and pools the token vectors of each text.
 *
 * <p>Safe for concurrent use, except that {@link #close()} must not race with {@link #run}.
 */
public final class Inference implements AutoCloseable {

    private static final String INPUT_IDS = "input_ids";
    private static final String ATTENTION_MASK = "attention_mask";
    private static final String TOKEN_TYPE_IDS = "token_type_ids";
    private static final int OUTPUT_RANK = 3;
    private static final String PROBE_TEXT = "ladr4j";
    private static final String TOKENIZER_TRUNCATION = "truncation";
    private static final String TOKENIZER_PADDING = "padding";
    private static final String TOKENIZER_MAX_LENGTH = "maxLength";
    private static final String TOKENIZER_MODEL_MAX_LENGTH = "modelMaxLength";
    private static final String DISABLED = "false";
    private static final String ENABLED = "true";

    private final OrtEnvironment environment;
    private final OrtSession session;
    // Not thread-safe in DJL, but it writes its settings only at construction and encodes through a read-only handle.
    private final HuggingFaceTokenizer tokenizer;
    private final boolean tokenTypeIdsRequired;
    private final int dimension;
    private volatile boolean closed;

    private Inference(OrtEnvironment environment, OrtSession session, HuggingFaceTokenizer tokenizer)
            throws OrtException {
        this.environment = environment;
        this.session = session;
        this.tokenizer = tokenizer;
        String outputName = session.getOutputNames().iterator().next();
        this.tokenTypeIdsRequired = session.getInputNames().contains(TOKEN_TYPE_IDS);
        int declaredDimension =
                declaredDimension(Objects.requireNonNull(session.getOutputInfo().get(outputName)));
        this.dimension =
                declaredDimension > 0 ? declaredDimension : run(new String[] {PROBE_TEXT}, Pooling.CLS)[0].length;
    }

    /**
     * Loads a model and its tokenizer.
     *
     * @param modelFile the ONNX file
     * @param tokenizerFile the {@code tokenizer.json} file
     * @param maxTokens the number of tokens after which a text is truncated
     * @return the inference, to close after use
     * @throws UncheckedIOException if the tokenizer cannot be read
     * @throws IllegalArgumentException if the model does not have the expected output
     * @throws IllegalStateException if ONNX Runtime rejects the model
     */
    public static Inference open(Path modelFile, Path tokenizerFile, int maxTokens) {
        HuggingFaceTokenizer tokenizer = newTokenizer(tokenizerFile, maxTokens);
        OrtEnvironment environment = OrtEnvironment.getEnvironment();
        @Nullable OrtSession session = null;
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            session = environment.createSession(modelFile.toString(), options);
            return new Inference(environment, session, tokenizer);
        } catch (OrtException e) {
            closeAfterFailure(session, tokenizer);
            throw new IllegalStateException("cannot load the ONNX model " + modelFile, e);
        } catch (RuntimeException e) {
            closeAfterFailure(session, tokenizer);
            throw e;
        }
    }

    /**
     * Returns the number of components of a token vector.
     *
     * @return the dimension declared by the model, or measured on a probe text if the model leaves it dynamic
     */
    public int dimension() {
        return dimension;
    }

    /**
     * Tokenizes, pads and runs one batch.
     *
     * @param texts the texts of the batch
     * @param pooling how to combine the token vectors of a text
     * @return one new vector per text, with {@link #dimension()} components
     * @throws IllegalStateException if this inference is closed or ONNX Runtime fails
     */
    public float[][] run(String[] texts, Pooling pooling) {
        if (closed) {
            throw new IllegalStateException("the encoder is closed");
        }
        Encoding[] encodings = tokenizer.batchEncode(texts);
        int batchSize = encodings.length;
        int sequenceLength = 0;
        for (Encoding encoding : encodings) {
            sequenceLength = Math.max(sequenceLength, encoding.getIds().length);
        }
        // Padding is never read by the model: its attention mask is 0, so its id is irrelevant and left at 0.
        long[] ids = new long[batchSize * sequenceLength];
        long[] mask = new long[batchSize * sequenceLength];
        long[] typeIds = new long[tokenTypeIdsRequired ? batchSize * sequenceLength : 0];
        for (int item = 0; item < batchSize; item++) {
            long[] itemIds = encodings[item].getIds();
            int offset = item * sequenceLength;
            System.arraycopy(itemIds, 0, ids, offset, itemIds.length);
            System.arraycopy(encodings[item].getAttentionMask(), 0, mask, offset, itemIds.length);
            if (tokenTypeIdsRequired) {
                System.arraycopy(encodings[item].getTypeIds(), 0, typeIds, offset, itemIds.length);
            }
        }
        return infer(ids, mask, typeIds, batchSize, sequenceLength, pooling);
    }

    /** Releases the session and the tokenizer; closing twice has no effect. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        tokenizer.close();
        try {
            session.close();
        } catch (OrtException e) {
            throw new IllegalStateException("cannot close the ONNX Runtime session", e);
        }
    }

    private float[][] infer(
            long[] ids, long[] mask, long[] typeIds, int batchSize, int sequenceLength, Pooling pooling) {
        long[] shape = {batchSize, sequenceLength};
        Map<String, OnnxTensor> inputs = new HashMap<>();
        try {
            inputs.put(INPUT_IDS, OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), shape));
            inputs.put(ATTENTION_MASK, OnnxTensor.createTensor(environment, LongBuffer.wrap(mask), shape));
            if (tokenTypeIdsRequired) {
                inputs.put(TOKEN_TYPE_IDS, OnnxTensor.createTensor(environment, LongBuffer.wrap(typeIds), shape));
            }
            try (OrtSession.Result result = session.run(inputs)) {
                OnnxValue output = result.get(0);
                if (!(output instanceof OnnxTensor tensor)) {
                    throw new IllegalStateException("the first model output is not a tensor: " + output);
                }
                // Pooled while the result is open, from the native buffer: no copy of the whole output.
                FloatBuffer hidden = tensor.getFloatBuffer();
                int outputDimension = Math.toIntExact(tensor.getInfo().getShape()[OUTPUT_RANK - 1]);
                if (hidden.remaining() != batchSize * sequenceLength * outputDimension) {
                    throw new IllegalStateException(String.format(
                            Locale.ROOT,
                            "the model output has %d values, expected %d texts x %d tokens x %d components",
                            hidden.remaining(),
                            batchSize,
                            sequenceLength,
                            outputDimension));
                }
                float[][] vectors = new float[batchSize][];
                for (int item = 0; item < batchSize; item++) {
                    vectors[item] = Embeddings.pool(pooling, hidden, mask, item, sequenceLength, outputDimension);
                }
                return vectors;
            }
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX Runtime inference failed", e);
        } finally {
            inputs.values().forEach(OnnxTensor::close);
        }
    }

    private static int declaredDimension(NodeInfo outputInfo) {
        if (!(outputInfo.getInfo() instanceof TensorInfo tensorInfo)
                || tensorInfo.type != OnnxJavaType.FLOAT
                || tensorInfo.getShape().length != OUTPUT_RANK) {
            throw new IllegalArgumentException(
                    "the model output must be a float [batch, tokens, dimension] tensor, but is "
                            + outputInfo.getInfo());
        }
        long[] shape = tensorInfo.getShape();
        return Math.toIntExact(Math.max(shape[OUTPUT_RANK - 1], 0));
    }

    private static HuggingFaceTokenizer newTokenizer(Path tokenizerFile, int maxTokens) {
        String limit = Integer.toString(maxTokens);
        Map<String, String> options = Map.of(
                TOKENIZER_TRUNCATION, ENABLED,
                TOKENIZER_PADDING, DISABLED,
                TOKENIZER_MAX_LENGTH, limit,
                TOKENIZER_MODEL_MAX_LENGTH, limit);
        try {
            return HuggingFaceTokenizer.newInstance(tokenizerFile, options);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void closeAfterFailure(@Nullable OrtSession session, HuggingFaceTokenizer tokenizer) {
        tokenizer.close();
        if (session != null) {
            try {
                session.close();
            } catch (OrtException ignored) {
                // The original failure matters more than a failure to release the half-opened session.
            }
        }
    }
}
