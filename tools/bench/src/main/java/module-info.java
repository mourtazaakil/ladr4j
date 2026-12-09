/**
 * Datasets and metrics to evaluate retrievers.
 *
 * <p>The module exports its API packages only.
 */
module io.github.mourtazaakil.ladr4j.bench {
    requires transitive io.github.mourtazaakil.ladr4j.core;
    requires java.net.http;
    requires jdk.management;
    requires tools.jackson.databind;

    exports io.github.mourtazaakil.ladr4j.bench.beir;
    exports io.github.mourtazaakil.ladr4j.bench.encoder;
    exports io.github.mourtazaakil.ladr4j.bench.metric;
    exports io.github.mourtazaakil.ladr4j.bench.run;
}
