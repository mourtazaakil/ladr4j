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
* **One Lucene index.** Text, metadata, vectors and the HNSW index live in Lucene; vectors are memory-mapped and
  compared with SIMD. The neighbor graph is maintained incrementally as documents are added and committed atomically
  with the index.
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

522,931 documents, the first 1,000 test queries by id, `multilingual-e5-small` embeddings, graph degree 32, index
merged into one segment, 100 hits per query, one query at a time on a 4-vCPU cloud machine with JDK 21. Latencies
exclude query encoding and include fetching the 100 hits from the index (about 1.7 ms for every method).

| Retriever | nDCG@10 | Recall@100 | p50 (ms) | p95 (ms) | Vectors compared |
| --- | --- | --- | --- | --- | --- |
| BM25 | 0.720 | 0.945 | 2.86 | 4.98 | 0 |
| Dense, exact | 0.868 | 0.994 | 83.63 | 88.58 | 522,931 |
| Dense, HNSW (candidates=100) | 0.865 | 0.990 | 2.10 | 2.48 | 1,321 |
| Dense, HNSW (candidates=500) | 0.867 | 0.992 | 3.35 | 4.00 | 5,128 |
| Hybrid, RRF (candidates=100) | 0.812 | 0.993 | 3.33 | 5.34 | 1,321 |
| LADR, proactive (seeds=50) | 0.867 | 0.991 | 3.30 | 4.94 | 907 |
| LADR, adaptive (seeds=20, width=8) | 0.866 | 0.989 | 2.65 | 4.46 | 200 |
| LADR, adaptive (seeds=50, width=8) | 0.868 | 0.993 | 2.89 | 4.69 | 204 |

Adaptive LADR reaches the quality of exhaustive dense search while comparing 0.04% of the corpus' vectors, 6 times
fewer than HNSW, and 29 times faster than exhaustive search. HNSW is faster on this index, because LADR first runs a
BM25 search, which costs more than the whole HNSW search; reducing that cost is the next work item. Building the
index took 381 s plus 138 s to merge it, with vectors already encoded; most of it is Lucene's HNSW graph, which LADR
only uses to build its own graph.

Run `ladr4j bench --dataset quora --queries 1000 --sweep` to reproduce it, with every configuration of each method,
on your machine.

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
