# ladr4j-bench

Evaluation tools for `ladr4j` retrievers: [BEIR](https://github.com/beir-cellar/beir) datasets, standard
information-retrieval metrics, and a runner that measures quality and latency of several retrievers on the same queries, and meters the cost of building an index.

## Dependency

```kotlin
implementation("io.github.mourtazaakil:ladr4j-bench:<version>")
```

Requires Java 21; the Maven coordinates follow the pattern of the [root README](../../README.md#installation). The quickest way to run a benchmark is the `ladr4j bench` command of [`ladr4j-cli`](../cli).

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
| `bench.encoder` | `CachedEncoder` keeps the vectors of another encoder in a file, so that a text is encoded once for all the runs; `PinnedQueryEncoder` holds the vectors of the queries in memory. |
| `bench.run` | `Benchmark` runs every query against every retriever; `BenchmarkReport` holds the mean of each metric, the latency percentiles (p50, p95), both for the search alone and end to end, and the mean number of documents scored, and renders them as Markdown (`toMarkdown()`) or CSV (`toCsv()`, one line per retriever, to plot quality against latency); `ResourceMeter` meters a phase (wall time, process CPU time, peak heap, bytes written) into a `ResourceUsage`; `IndexingReport` renders the cost of a build (indexing, encoding, later phases such as a merge, index size on disk); `Environment` describes the JVM and the machine. |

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

## Results on Quora

522,931 documents, all 10,000 test queries, `multilingual-e5-small` embeddings, 100 hits per query, one query at a
time on a 4-vCPU cloud machine with JDK 21. Each method runs on a corpus holding only the index it needs, merged into
one segment (see [Comparing methods that need different indexes](#comparing-methods-that-need-different-indexes));
the neighbor graph has degree 32. Latencies exclude query encoding. The search
latency stops once the hits are ranked; the end-to-end latency also loads the 100 hits from the index, a cost of
about 1.2 ms that every method pays.

| Retriever | nDCG@10 | Recall@100 | Search p50 (ms) | Search p95 (ms) | End-to-end p50 (ms) | End-to-end p95 (ms) | Vectors compared |
| --- | --- | --- | --- | --- | --- | --- | --- |
| BM25 | 0.742 | 0.948 | 1.09 | 2.89 | 2.27 | 4.25 | 0 |
| Dense, exact | 0.882 | 0.995 | 97.20 | 119.52 | 98.47 | 120.88 | 522,931 |
| Dense, HNSW (candidates=100) | 0.876 | 0.987 | 0.40 | 0.54 | 1.52 | 1.76 | 1,341 |
| Dense, HNSW (candidates=200) | 0.880 | 0.991 | 0.74 | 1.03 | 1.88 | 2.33 | 2,372 |
| Dense, HNSW (candidates=500) | 0.881 | 0.993 | 1.79 | 2.51 | 3.01 | 4.13 | 5,257 |
| Hybrid, RRF (candidates=100) | 0.824 | 0.994 | 1.56 | 3.38 | 2.73 | 4.69 | 1,341 |
| LADR, proactive (seeds=10) | 0.867 | 0.968 | 0.32 | 0.68 | 1.44 | 1.92 | 204 |
| LADR, adaptive (seeds=10, width=8) | 0.876 | 0.984 | 0.37 | 0.74 | 1.51 | 1.98 | 220 |
| LADR, adaptive (seeds=50, width=8) | 0.880 | 0.990 | 0.42 | 0.83 | 1.56 | 2.09 | 208 |
| LADR, adaptive (seeds=100, width=8) | 0.881 | 0.992 | 0.44 | 0.86 | 1.57 | 2.09 | 240 |
| LADR, adaptive (seeds=100, width=32) | 0.882 | 0.993 | 0.61 | 1.09 | 1.75 | 2.31 | 719 |

Adaptive LADR reaches the quality of exhaustive dense search, which HNSW does not reach even with 500 candidates.
At equal quality it searches as fast as HNSW at nDCG@10 0.876, 1.8 times faster at 0.880 and 4 times faster at
0.881, comparing 6 to 22 times fewer vectors. Its seeds come from a BM25 search over the rarest terms of the query
only, so frequent terms do not make it walk long postings lists. That BM25 search still varies with the query:
at the lowest quality target the 95th percentile of LADR is above that of HNSW (0.74 ms against 0.54 ms), while
from nDCG@10 0.880 upwards LADR is ahead at both percentiles.

Building, with vectors already encoded:

| Corpus | Indexing | Merge | Total | Size on disk |
| --- | --- | --- | --- | --- |
| Neighbor graph, flat vectors | 222 s | 4 s | 226 s | 855 MiB |
| HNSW | 121 s | 227 s | 348 s | 832 MiB |

Linking a document into the neighbor graph starts from documents sharing its rarest terms, read from the postings
without scoring them, then explores the graph with its vector. The neighbor graph is the cheaper index to build.

### Under a memory limit

The same corpora, on the first 1,000 test queries, with each method alone in a JVM under a cgroup memory limit: a
768 MiB heap, about 110 MiB of other JVM memory, and the rest of the limit for the page cache, which must hold the
830 MiB index. The page cache was dropped before each run, 1,000 other queries warmed it up, and Lucene was told that
reads are random (see [Measuring under a memory limit](#measuring-under-a-memory-limit)). Search
latency, at the best quality of each method on these queries:

| Memory limit (page cache left) | HNSW (candidates=500), nDCG@10 0.867 | LADR adaptive (seeds=100, width=8), nDCG@10 0.868 | Disk reads per query |
| --- | --- | --- | --- |
| none | 1.68 ms | 0.44 ms | 0 / 0 |
| 1,650 MiB (about 770 MiB) | 12.2 ms | 0.63 ms | 0.9 MiB / 0.02 MiB |
| 1,400 MiB (about 520 MiB) | 83.7 ms | 3.6 ms | 8.0 MiB / 0.32 MiB |
| 1,200 MiB (about 320 MiB) | 155 ms | 6.6 ms | 14.4 MiB / 0.63 MiB |
| 1,050 MiB (about 170 MiB) | 220 ms | 8.5 ms | 20.1 MiB / 0.90 MiB |

Once the index no longer fits in memory, a query reads about one 4 KiB page from the disk per vector it compares, so
latency follows the number of vectors compared rather than the computation. At this quality HNSW compares 5,150
vectors and LADR 230, and the gap between them grows from 4 times with the index in memory to 26 times under the
tightest limit. At equal cost per vector, the gap is only that of the vectors compared: with their default settings,
which compare 1,314 vectors for HNSW (nDCG@10 0.862) and 690 for LADR (0.868), each run alone, LADR is about twice
as fast under every limit (24 ms against 49 ms at 1,050 MiB). BM25 stays near 1 ms throughout, because its postings
are small enough to stay cached, which is also what keeps the seed search of LADR cheap.

Run `ladr4j bench --dataset quora --sweep` to reproduce it, with every configuration of each method, on your machine.

## Comparing methods that need different indexes

A corpus maintains only the vector indexes it is created with, so one corpus does not have to carry what a method does
not use. `ladr4j bench` builds two corpora from the same cached vectors: a default one (flat vectors and the neighbor
graph) for BM25, exact dense search and LADR, and an HNSW one (no neighbor graph) for dense HNSW and hybrid RRF. Each
method runs on its own corpus with the same queries, limit and machine, and each build is metered and reported
separately. That is a fair comparison of the lifecycle: LADR does not pay for HNSW, HNSW does not pay for the neighbor
graph. When you use the runner from code, do the same: open one corpus per approach with
`Corpus.Config.withVectorIndexes(...)`, meter each build with its own `ResourceMeter`, and pass the retrievers of both
to one `Benchmark` run.

## Measuring under a memory limit

**Why.** On a machine with enough memory, the whole index ends up in the operating system's page cache after the first
queries, and every method is measured on memory-resident data. On a small machine the index may be larger than the
memory left for the page cache. Lucene memory-maps its files, so queries then fault pages in from the disk and evict
others, and a method that touches fewer pages, or touches them more locally, is faster for that reason alone. That is
a property of the method and the hardware that a run with everything cached cannot show.

**How.** Run `ladr4j bench` once per method, each in its own JVM under the limit, so that the page cache holds only
what that method reads:

```shell
for method in bm25 exact_dense hnsw_dense rrf_hybrid proactive_ladr adaptive_ladr; do
  JAVA_OPTS="-Xms256m -Xmx256m" \
  systemd-run --user --scope -p MemoryMax=1G \
    ladr4j bench --dataset scifact --methods "$method" --queries 100 --warmup 200 --csv "$method.csv"
done
```

* `--methods` runs only the given methods and opens only the corpora they need (the neighbor graph for BM25, exact
  dense and LADR, the HNSW graph for HNSW and RRF), so no other index takes heap or page cache. All methods in one JVM
  would share one page cache: what one method reads is evicted or kept for the next, and the order biases the result.
* Fix the heap with `-Xms` and `-Xmx` (the launcher reads `JAVA_OPTS`, and `LADR4J_OPTS`), to the same value for every
  method. The limit covers the heap, the native memory of the JVM and the page cache, so the heap decides how much is
  left for the cache. The embedding model, a few hundred MiB of native memory, is opened only if a vector is missing
  from the vector cache, so seed the cache with a run without limit first.
* `MemoryMax` is a cgroup v2 limit, set here with `systemd-run` in a systemd user session. Without systemd, create a
  cgroup under `/sys/fs/cgroup`, write the limit to its `memory.max` and the process id to its `cgroup.procs`. Choose a
  limit that is larger than the heap and the native memory, and smaller than the index (see the sizes of the corpora in
  the output), or the process is killed or nothing is evicted.
* Warm up long enough to reach a steady state, with `--warmup`. With `--queries`, the warm-up queries are queries that
  are not measured, so the pages they bring in are not those of the measured queries. Without `--queries` there are no
  spare queries and the warm-up repeats the first measured ones, which leaves their pages in the cache.
* Expect no read-ahead on vector files: the corpus opens them with random read advice, because Lucene 10.6 does not
  advise the kernel itself and each page fault would read ahead up to 128 KiB that the query does not use. On Quora,
  under a 1.2 GiB limit, HNSW read 72 MiB per query without it and 3.8 MiB with it.
* Run every method under the same limit, heap and warm-up, and give them in the results. Between runs, drop the page
  cache (`echo 3 > /proc/sys/vm/drop_caches`, as root) so that each method starts from the same state.

**What the disk reads column means.** `Disk reads (KiB/query)` is the mean number
of bytes the process read from storage per measured query: the growth of the `read_bytes` counter of `/proc/self/io`
around that method's measured queries, divided by their number. It counts the page-cache misses, including those of
memory-mapped files, which reads through the file API would not tell apart from hits. Near zero means the queries ran
from memory. A large value means the latency includes waiting for the disk, and a method with a lower value is less
sensitive to the memory limit. The counter is process-wide, so other threads of the JVM are included, and it is
available on Linux only: elsewhere the column shows `n/a`, in the Markdown and the CSV alike. With several methods in one
JVM, the value of each also depends on what the previous ones left in the cache.

When you use the runner from code, `Benchmark.run(dataset, spareQueries, retrievers, metrics)` warms up on queries
that are not measured; `BeirDataset.spareQueries` returns those that `withQueryLimit` left out.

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
