# ladr4j

**Lexically-accelerated dense retrieval for Java, on Apache Lucene.**

Dense retrieval finds passages by meaning, but scoring every document is slow, and approximate indexes trade recall
for speed. `ladr4j` implements LADR (Kulkarni et al., SIGIR 2023): BM25 finds a few *seed* documents cheaply, a
precomputed graph of nearest neighbors leads from them to the semantically close documents, and only that small
neighborhood is scored with embeddings. The result is close to exhaustive dense search for a fraction of the work.

`ladr4j` is meant to be dropped into a RAG application: it indexes your passages, retrieves them with LADR or five
reference strategies behind one interface, and plugs into LangChain4j, Spring AI and any MCP-capable agent.

## Features

* **Two LADR variants.** `ProactiveLadrRetriever` scores the seeds and their neighbors in one pass;
  `AdaptiveLadrRetriever` keeps expanding the neighborhood of the best documents until they stop changing.
* **Five reference retrievers** behind the same `Retriever` interface: BM25, exact dense, HNSW dense, and hybrid
  BM25 + HNSW with Reciprocal Rank Fusion. Swap strategies by configuration, compare them on equal terms.
* **One Lucene index.** Text, metadata and vectors live in Lucene; vectors are memory-mapped and compared with
  SIMD, and stored flat unless you ask for Lucene's HNSW index, which only the HNSW and hybrid retrievers need. The
  neighbor graph is maintained incrementally as documents are added and committed atomically with the index.
* **Metadata filters.** `Filter.equal`, `anyOf` and `allOf` restrict any retriever to the documents whose metadata
  match, for multi-tenant or per-language search.
* **Ready for agents.** A `ContentRetriever` for LangChain4j, a `DocumentRetriever` and Spring Boot auto-configuration
  for Spring AI, and an MCP server that any MCP-capable agent can call.
* **Local embeddings.** `ladr4j-encoder-onnx` runs Hugging Face models with ONNX Runtime, pinned and checksummed.
  Or bring the embedding model your application already uses.
* **Observable.** Spans and metrics through the OpenTelemetry API; no-op unless an SDK or the Java agent is present.
* **Measurable.** `ladr4j-bench` downloads BEIR datasets and reports nDCG, recall, MRR and latency for every retriever.

## Quick start

Requires Java 21 or later.

```kotlin
dependencies {
    implementation(platform("io.github.mourtazaakil:ladr4j-bom:<version>"))
    implementation("io.github.mourtazaakil:ladr4j-core")
    implementation("io.github.mourtazaakil:ladr4j-encoder-onnx")
}
```

```java
try (OnnxEncoder encoder = OnnxEncoder.open(Model.MULTILINGUAL_E5_SMALL);
        Corpus corpus = Corpus.open(Path.of("data/corpus"), Corpus.Config.of(encoder))) {

    corpus.add(List.of(
            Document.of("paris", "Paris is the capital and largest city of France."),
            Document.of("everest", "Mount Everest is the highest mountain above sea level.")));
    corpus.commit();

    Retriever retriever = AdaptiveLadrRetriever.of(corpus);
    Response response = retriever.retrieve(Request.of("What is the capital of France?", 5));
    response.hits().forEach(hit -> System.out.println(hit.score() + " " + hit.document().id()));
}
```

Run the JVM with `--add-modules jdk.incubator.vector` to let Lucene compare vectors with SIMD instructions.

## Command line

```shell
./gradlew :ladr4j-cli:installDist
export PATH="$PWD/ladr4j-cli/build/install/ladr4j/bin:$PATH"

ladr4j index --corpus data/corpus --input passages.jsonl     # {"id": "...", "text": "...", "metadata": {...}} per line
ladr4j search --corpus data/corpus "What is the capital of France?"
ladr4j serve --corpus data/corpus                            # MCP server over standard input and output
```

See [`ladr4j-cli`](ladr4j-cli) for every option, and [`ladr4j-mcp`](ladr4j-mcp) to declare the server in an agent.

## Modules

| Module | Purpose |
|---|---|
| [`ladr4j-core`](ladr4j-core) | Corpus, neighbor graph, the six retrievers, telemetry. Depends on Lucene only. |
| [`ladr4j-encoder-onnx`](ladr4j-encoder-onnx) | `Encoder` running a Hugging Face model locally with ONNX Runtime. |
| [`ladr4j-langchain4j`](ladr4j-langchain4j) | `Ladr4jContentRetriever` for LangChain4j RAG, `Langchain4jEncoder` to reuse a LangChain4j `EmbeddingModel`. |
| [`ladr4j-spring-ai`](ladr4j-spring-ai) | `Ladr4jDocumentRetriever` for Spring AI RAG, `SpringAiEncoder`, and Spring Boot auto-configuration. |
| [`ladr4j-mcp`](ladr4j-mcp) | `Ladr4jMcpServer`: a Model Context Protocol server that lets any MCP-capable agent search a corpus. |
| [`ladr4j-bench`](ladr4j-bench) | BEIR datasets, IR metrics and a benchmark runner. |
| [`ladr4j-cli`](ladr4j-cli) | Command-line tool: `ladr4j index`, `search`, `serve` (MCP) and `bench`. |
| [`ladr4j-bom`](ladr4j-bom) | Bill of materials aligning the versions of every module. |

## Benchmark

```shell
ladr4j bench --dataset scifact
```

The command downloads the dataset and the model, indexes the corpus once, then evaluates every retriever on the
test queries and prints a Markdown table of quality, latency and documents scored. Queries are encoded before the
measurement, so latencies compare retrieval, not the embedding model.

### Results on Quora

522,931 documents, all 10,000 test queries, `multilingual-e5-small` embeddings, 100 hits per query, one query at a
time on a 4-vCPU cloud machine with JDK 21. Each method runs on a corpus holding only the index it needs, built from
the same vectors and merged into one segment: LADR's neighbor graph (degree 32) over flat vectors for BM25, exact
and LADR retrieval, Lucene's HNSW index for HNSW and hybrid retrieval. Latencies exclude query encoding. The search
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
only, so frequent terms no longer make it walk long postings lists. That BM25 search still varies with the query:
at the lowest quality target the 95th percentile of LADR is above that of HNSW (0.74 ms against 0.54 ms), while
from nDCG@10 0.880 upwards LADR is ahead at both percentiles.

Building, with vectors already encoded:

| Corpus | Indexing | Merge | Total | Size on disk |
| --- | --- | --- | --- | --- |
| Neighbor graph, flat vectors | 222 s | 4 s | 226 s | 855 MiB |
| HNSW | 121 s | 227 s | 348 s | 832 MiB |

Linking a document into the neighbor graph starts from documents sharing its rarest terms, read from the postings
without scoring them, then explores the graph with its vector. The HNSW corpus took 230 s in an earlier, quieter
run; either way, the neighbor graph is now the cheaper index to build.

### Under a memory limit

The same corpora, on the first 1,000 test queries, with each method alone in a JVM under a cgroup memory limit: a
768 MiB heap, about 110 MiB of other JVM memory, and the rest of the limit for the page cache, which must hold the
830 MiB index. The page cache was dropped before each run, 1,000 other queries warmed it up, and Lucene was told that
reads are random (see [Measuring under a memory limit](ladr4j-bench/README.md#measuring-under-a-memory-limit)). Search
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

Run `ladr4j bench --dataset quora --sweep` to reproduce it, with every configuration of each method, on your
machine.

## Documentation

* [Architecture](docs/architecture.md): how the corpus, the graph and the retrievers work, storage, concurrency, telemetry.
* [Conventions](docs/conventions.md): the rules the code follows.
* [Contributing](CONTRIBUTING.md) and [security policy](SECURITY.md).

## Reference

Hrishikesh Kulkarni, Sean MacAvaney, Nazli Goharian, Ophir Frieder.
*Lexically-Accelerated Dense Retrieval.* SIGIR 2023, pages 152–162.
[doi:10.1145/3539618.3591715](https://doi.org/10.1145/3539618.3591715)

## License

[Apache License 2.0](LICENSE).
