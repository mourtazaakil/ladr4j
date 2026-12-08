/**
 * Lexically-accelerated dense retrieval (LADR) on Apache Lucene.
 *
 * <p>The module exports its API package only. Packages named {@code internal} are implementation details and carry no
 * compatibility guarantee.
 */
module io.github.mourtazaakil.ladr4j.core {
    requires transitive io.opentelemetry.api;
    requires transitive org.apache.lucene.core;
    requires transitive org.jspecify;
    requires org.apache.lucene.queries;
    requires org.slf4j;

    exports io.github.mourtazaakil.ladr4j.core;

    provides org.apache.lucene.codecs.KnnVectorsFormat with
            io.github.mourtazaakil.ladr4j.core.internal.lucene.Ladr4jFlatVectorsFormat;
}
