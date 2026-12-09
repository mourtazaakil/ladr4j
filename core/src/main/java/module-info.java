/**
 * Lexically-accelerated dense retrieval (LADR) on Apache Lucene.
 *
 * <p>The module exports its API packages only. Packages named {@code internal} are implementation details and carry no
 * compatibility guarantee.
 */
// The modules that the internal package is exported to depend on this one, so they cannot be found when it compiles.
@SuppressWarnings("module")
module io.github.mourtazaakil.ladr4j.core {
    requires transitive io.opentelemetry.api;
    requires transitive org.apache.lucene.core;
    requires transitive org.jspecify;
    requires org.slf4j;

    exports io.github.mourtazaakil.ladr4j.core.corpus;
    exports io.github.mourtazaakil.ladr4j.core.retrieval;

    // Shared argument checks, for the ladr4j modules only. The adapters without a module-info are named by the
    // Automatic-Module-Name of their jar, which applies when they are on the module path.
    exports io.github.mourtazaakil.ladr4j.core.internal.util to
            io.github.mourtazaakil.ladr4j.bench,
            io.github.mourtazaakil.ladr4j.encoder.onnx,
            io.github.mourtazaakil.ladr4j.langchain4j,
            io.github.mourtazaakil.ladr4j.mcp,
            io.github.mourtazaakil.ladr4j.spring.ai;

    provides org.apache.lucene.codecs.KnnVectorsFormat with
            io.github.mourtazaakil.ladr4j.core.internal.lucene.Ladr4jFlatVectorsFormat;
}
