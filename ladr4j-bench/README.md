# ladr4j-bench

Evaluation tools for `ladr4j` retrievers: [BEIR](https://github.com/beir-cellar/beir) datasets, standard
information-retrieval metrics, and a runner that measures quality and latency of several retrievers on the same queries.

## Dependency

```kotlin
implementation("io.github.mourtazaakil:ladr4j-bench:<version>")
```

```xml
<dependency>
  <groupId>io.github.mourtazaakil</groupId>
  <artifactId>ladr4j-bench</artifactId>
  <version>VERSION</version>
</dependency>
```

Requires Java 21. The quickest way to run a benchmark is the `ladr4j bench` command of [`ladr4j-cli`](../ladr4j-cli).

## Example

```java
Path directory = BeirDataset.download("scifact", Path.of("cache/datasets"));
BeirDataset dataset = BeirDataset.load(directory, "test");

corpus.add(dataset.corpus());
corpus.commit();

BenchmarkReport report = Benchmark.of(Benchmark.Config.defaults()).run(
        dataset,
        Map.of("BM25", Bm25Retriever.of(corpus), "LADR, adaptive", AdaptiveLadrRetriever.of(corpus)),
        List.of(NdcgMetric.at(10), RecallMetric.at(100)));
System.out.print(report.toMarkdown());
```

## Packages

| Package | Content |
|---|---|
| `bench.beir` | `BeirDataset`: download (archives pinned by checksum) and load a dataset; `Qrels`: relevance judgments. |
| `bench.metric` | `Metric` and its implementations `NdcgMetric`, `RecallMetric`, `MrrMetric`, each created with `at(k)`. |
| `bench.run` | `CachedEncoder` keeps the vectors of another encoder in a file, so that a text is encoded once for all the runs; `Benchmark` runs every query against every retriever; `BenchmarkReport` holds the mean of each metric, the latency percentiles (p50, p95) and the mean number of documents scored, and renders them as Markdown. |

## Configuration

| `Benchmark.Config` | Default | Meaning |
|---|---|---|
| `limit` | 100 | Hits requested per query; must cover the largest metric cutoff. |
| `warmupQueries` | 100 | Queries each retriever answers before any retriever is measured, so that the JIT compiler and the page cache are warm. |

`CachedEncoder.open(encoder, file, encoderId)` wraps an encoder with a persistent cache of vectors. Passages and queries
with the same text get different vectors, and a file written for another encoder identifier, dimension or similarity is
rejected. Only keys and offsets are held in memory.

```java
try (CachedEncoder encoder = CachedEncoder.open(onnxEncoder, Path.of("cache/quora.vectors"), "multilingual_e5_small")) {
    Corpus corpus = Corpus.open(directory, Corpus.Config.of(encoder));
    // ...
    System.out.println(encoder.computedVectors() + " vectors encoded in " + encoder.computingTime());
}
```

Latency is wall-clock time per query, measured sequentially on one thread.
