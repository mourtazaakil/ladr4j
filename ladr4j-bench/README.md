# ladr4j-bench

Evaluation tools for `ladr4j` retrievers: [BEIR](https://github.com/beir-cellar/beir) datasets, standard
information-retrieval metrics, and a runner that measures quality and latency of several retrievers on the same queries, and meters the cost of building an index.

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
Files.writeString(Path.of("results.csv"), report.toCsv());
```

To compare methods as quality/latency curves, pass one entry per configuration (for example several `candidateCount`
values of the same retriever, under distinct names). Every retriever is warmed up before any is measured, so the order
of the entries does not favor any of them.

## Packages

| Package | Content |
|---|---|
| `bench.beir` | `BeirDataset`: download (archives pinned by checksum) and load a dataset; `Qrels`: relevance judgments. |
| `bench.metric` | `Metric` and its implementations `NdcgMetric`, `RecallMetric`, `MrrMetric`, each created with `at(k)`. |
| `bench.run` | `CachedEncoder` keeps the vectors of another encoder in a file, so that a text is encoded once for all the runs; `Benchmark` runs every query against every retriever; `BenchmarkReport` holds the mean of each metric, the latency percentiles (p50, p95), both for the search alone and end to end, and the mean number of documents scored, and renders them as Markdown (`toMarkdown()`) or CSV (`toCsv()`, one line per retriever, to plot quality against latency); `ResourceMeter` meters a phase (wall time, process CPU time, peak heap, bytes written) into a `ResourceUsage`; `IndexingReport` renders the cost of a build (indexing, encoding, later phases such as a merge, index size on disk); `Environment` describes the JVM and the machine. |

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

Latency is wall-clock time per query, measured sequentially on one thread, and reported twice. The search latency
(`search p50`, `search p95`) stops before the stored documents of the hits are loaded, which compares how well each
method finds its hits; the end-to-end latency (`p50`, `p95`) includes that loading, which is what an application waits
for. Both come from `Response.Statistics`, so every retriever is timed at the same two points.

## Comparing methods that need different indexes

A corpus maintains only the vector indexes it is created with, so one corpus does not have to carry what a method does
not use. `ladr4j bench` builds two corpora from the same cached vectors: a default one (flat vectors and the neighbor
graph) for BM25, exact dense search and LADR, and an HNSW one (no neighbor graph) for dense HNSW and hybrid RRF. Each
method runs on its own corpus with the same queries, limit and machine, and each build is metered and reported
separately. That is a fair comparison of the lifecycle: LADR does not pay for HNSW, HNSW does not pay for the neighbor
graph. When you use the runner from code, do the same: open one corpus per approach with
`Corpus.Config.withVectorIndexes(...)`, meter each build with its own `ResourceMeter`, and pass the retrievers of both
to one `Benchmark` run.

## Lifecycle cost

A method that is fast to query but expensive to build must not look better than it is, so a build is metered too:

```java
ResourceMeter meter = ResourceMeter.start();
corpus.add(documents);
corpus.commit();
ResourceUsage usage = meter.stop();
IndexingReport report = new IndexingReport(documents.size(), usage, encoder.computingTime(), encoder.computedVectors(),
        List.of(), IndexingReport.sizeOnDisk(directory));
System.out.println(Environment.current().toLine());
System.out.print(report.toMarkdown());
```

Semantics and limits of `ResourceUsage`:

* `wallTime` is the elapsed time; `cpuTime` is the CPU time of the whole process (all threads, garbage collection and JIT
  compilation included), so it can exceed the wall time.
* `peakHeapBytes` is the sum of the peaks of the heap memory pools, reset when the meter starts. It includes garbage not
  yet collected, so it overestimates the live data and depends on the collector and the heap size.
* `bytesWritten` is the `write_bytes` counter of `/proc/self/io` (Linux): what the process asked the kernel to write,
  Lucene merges included, whether or not it reached the disk. Elsewhere it is `ResourceUsage.UNAVAILABLE` (-1), rendered
  as `n/a`.
* The measures are process-wide: meter one phase at a time.

`IndexingReport` takes later phases (for example a merge) as a list of named `IndexingReport.Phase`, each with its own
`ResourceUsage`. `encodingTime` is the delta of `CachedEncoder.computingTime()` over the build, summed over threads.
