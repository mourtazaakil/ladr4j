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
and LADR retrieval, Lucene's HNSW index for HNSW and hybrid retrieval. Latencies exclude query encoding and include
loading the 100 hits from the index, a cost every method pays; `ladr4j bench` also reports the search latency, which
leaves that loading out.

| Retriever | nDCG@10 | Recall@100 | p50 (ms) | p95 (ms) | Vectors compared |
| --- | --- | --- | --- | --- | --- |
| BM25 | 0.742 | 0.948 | 2.64 | 5.95 | 0 |
| Dense, exact | 0.882 | 0.995 | 110.57 | 189.16 | 522,931 |
| Dense, HNSW (candidates=100) | 0.876 | 0.987 | 1.79 | 3.95 | 1,341 |
| Dense, HNSW (candidates=200) | 0.880 | 0.991 | 2.20 | 4.17 | 2,372 |
| Dense, HNSW (candidates=500) | 0.881 | 0.993 | 3.61 | 7.44 | 5,257 |
| Hybrid, RRF (candidates=100) | 0.824 | 0.994 | 3.28 | 6.69 | 1,341 |
| LADR, proactive (seeds=10) | 0.868 | 0.970 | 2.18 | 5.01 | 207 |
| LADR, adaptive (seeds=10, width=8) | 0.876 | 0.983 | 2.19 | 5.12 | 221 |
| LADR, adaptive (seeds=50, width=8) | 0.880 | 0.990 | 2.51 | 5.91 | 210 |
| LADR, adaptive (seeds=50, width=16) | 0.881 | 0.992 | 2.49 | 4.84 | 385 |
| LADR, adaptive (seeds=100, width=32) | 0.882 | 0.993 | 2.95 | 5.98 | 740 |

Adaptive LADR reaches the quality of exhaustive dense search, which HNSW does not reach even with 500 candidates.
At nDCG@10 0.881 it answers in 2.49 ms against 3.61 ms for HNSW, comparing 14 times fewer vectors. At lower
quality targets HNSW is faster, by 0.3 to 0.4 ms, because LADR first runs a BM25 search, which costs more than a
short HNSW search. The machine was noisier during this run than during earlier ones: every method, BM25 included,
is about 10% slower than before, so compare rows within the table rather than across runs.

Building, with vectors already encoded:

| Corpus | Indexing | Merge | Total | Size on disk |
| --- | --- | --- | --- | --- |
| Neighbor graph, flat vectors | 222 s | 4 s | 226 s | 855 MiB |
| HNSW | 121 s | 227 s | 348 s | 832 MiB |

Linking a document into the neighbor graph starts from documents sharing its rarest terms, read from the postings
without scoring them, then explores the graph with its vector. The HNSW corpus took 230 s in an earlier, quieter
run; either way, the neighbor graph is now the cheaper index to build.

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
