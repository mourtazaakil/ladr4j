/**
 * An {@link io.github.mourtazaakil.ladr4j.core.corpus.Encoder} that runs a Hugging Face sentence-embedding model locally, on
 * the CPU, with ONNX Runtime.
 *
 * <p>The module exports its API package only. Packages named {@code internal} are implementation details and carry no
 * compatibility guarantee.
 */
module io.github.mourtazaakil.ladr4j.encoder.onnx {
    requires transitive io.github.mourtazaakil.ladr4j.core;
    requires ai.djl.tokenizers;
    requires com.microsoft.onnxruntime;
    requires java.net.http;

    exports io.github.mourtazaakil.ladr4j.encoder.onnx;
}
