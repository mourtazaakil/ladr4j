<a id="readme-top"></a>

[![License][license-shield]][license-url]
[![CI][ci-shield]][ci-url]
[![Java][java-shield]][java-url]

<div align="center">
  <h3 align="center">ladr4j</h3>
  <p align="center">
    Lexically accelerated dense retrieval for Java, on Apache Lucene:
    close to exhaustive dense search for a fraction of the vector comparisons.
    <br />
    <a href="https://github.com/mourtazaakil/ladr4j/issues/new?labels=bug">Report Bug</a>
    &middot;
    <a href="https://github.com/mourtazaakil/ladr4j/issues/new?labels=enhancement">Request Feature</a>
  </p>
</div>

<details>
  <summary>Table of Contents</summary>
  <ol>
    <li><a href="#about-the-project">About The Project</a><ul><li><a href="#built-with">Built With</a></li></ul></li>
    <li><a href="#getting-started">Getting Started</a>
      <ul><li><a href="#prerequisites">Prerequisites</a></li><li><a href="#installation">Installation</a></li></ul>
    </li>
    <li><a href="#usage">Usage</a></li>
    <li><a href="#technical-limitations">Technical limitations</a></li>
    <li><a href="#contributing">Contributing</a></li>
    <li><a href="#license">License</a></li>
    <li><a href="#contact">Contact</a></li>
  </ol>
</details>

## About The Project

Dense retrieval finds passages by meaning, but scoring every document is slow, and approximate indexes trade recall
for speed. `ladr4j` implements **LADR** ([Kulkarni et al., SIGIR 2023][paper-url]): BM25 finds a few seed documents
cheaply, a precomputed graph of nearest neighbors leads from them to the semantically close documents, and only that
small neighborhood is scored with embeddings.

The library indexes passages in one Lucene index, retrieves them with LADR (a proactive and an adaptive variant) or
with four reference strategies behind one `Retriever` interface (BM25, exact dense, HNSW dense, hybrid BM25 + HNSW),
and plugs into LangChain4j, Spring AI and any MCP-capable agent. Embeddings come from a local ONNX model or from the
embedding model an application already uses. The design is described in [`docs/design.md`](docs/design.md).

On Quora (522,931 documents, 10,000 queries, `multilingual-e5-small`, one query at a time on 4 vCPUs), each method on a
corpus holding only the index it needs, in one segment:

| Retriever | nDCG@10 | Recall@100 | Search p50 | Vectors compared | Search p50 at a 1,050 MiB limit |
| --- | --- | --- | --- | --- | --- |
| BM25 | 0.742 | 0.948 | 1.09 ms | 0 | about 1 ms |
| Dense, exact | 0.882 | 0.995 | 97.20 ms | 522,931 | not measured |
| Dense, HNSW (candidates=500) | 0.881 | 0.993 | 1.79 ms | 5,257 | 220 ms |
| LADR, adaptive (seeds=100, width=8) | 0.881 | 0.992 | 0.44 ms | 240 | 8.5 ms |

The last column comes from a separate run on the first 1,000 queries, each method alone in a JVM under a cgroup
memory limit that leaves about 170 MiB of page cache for an index of 855 MiB (LADR) or 832 MiB (HNSW). The full tables
(every configuration, build cost, other limits) and the method are in [`tools/bench/README.md`](tools/bench/README.md).

### Built With

* [Apache Lucene](https://lucene.apache.org), the index, BM25 and vector storage
* [ONNX Runtime](https://onnxruntime.ai), local embedding models
* [LangChain4j](https://docs.langchain4j.dev), [Spring AI](https://docs.spring.io/spring-ai/reference/) and the
  [MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk), the integrations
* [picocli](https://picocli.info), the command line
* [OpenTelemetry](https://opentelemetry.io), spans and metrics

<p align="right">(<a href="#readme-top">↑</a>)</p>

## Getting Started

### Prerequisites

* Java 21 or later (CI runs on 21 and 25). Run the JVM with `--add-modules jdk.incubator.vector` to let Lucene compare
  vectors with SIMD instructions; the `ladr4j` launcher does it.

### Installation

The artifacts are in group `io.github.mourtazaakil`, versions aligned by `ladr4j-bom`.

```kotlin
dependencies {
    implementation(platform("io.github.mourtazaakil:ladr4j-bom:<version>"))
    implementation("io.github.mourtazaakil:ladr4j-core")
    implementation("io.github.mourtazaakil:ladr4j-encoder-onnx")
}
```

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.github.mourtazaakil</groupId>
      <artifactId>ladr4j-bom</artifactId>
      <version>VERSION</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
<dependencies>
  <dependency>
    <groupId>io.github.mourtazaakil</groupId>
    <artifactId>ladr4j-core</artifactId>
  </dependency>
  <dependency>
    <groupId>io.github.mourtazaakil</groupId>
    <artifactId>ladr4j-encoder-onnx</artifactId>
  </dependency>
</dependencies>
```

<p align="right">(<a href="#readme-top">↑</a>)</p>

## Usage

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

The command line indexes a JSON Lines file (`{"id": "...", "text": "...", "metadata": {...}}` per line), searches it and
serves it to agents over MCP:

```sh
./gradlew :ladr4j-cli:installDist
export PATH="$PWD/tools/cli/build/install/ladr4j/bin:$PATH"

ladr4j index --corpus data/corpus --input passages.jsonl
ladr4j search --corpus data/corpus "What is the capital of France?"
ladr4j serve --corpus data/corpus
ladr4j bench --dataset scifact
```

| Module | Content |
|---|---|
| [`ladr4j-core`](core/README.md) | `Corpus`, neighbor graph, six retrievers, telemetry; depends on Lucene, the OpenTelemetry API, the SLF4J API and JSpecify only |
| [`ladr4j-encoder-onnx`](adapters/encoder-onnx/README.md) | `OnnxEncoder`, a Hugging Face model run locally with ONNX Runtime |
| [`ladr4j-langchain4j`](adapters/langchain4j/README.md) | `Ladr4jContentRetriever`, `Langchain4jEncoder` |
| [`ladr4j-spring-ai`](adapters/spring-ai/README.md) | `Ladr4jDocumentRetriever`, `SpringAiEncoder`, Spring Boot auto-configuration |
| [`ladr4j-mcp`](adapters/mcp/README.md) | `Ladr4jMcpServer`, a Model Context Protocol server with a `search` tool |
| [`ladr4j-bench`](tools/bench/README.md) | BEIR datasets, metrics, benchmark runner and results |
| [`ladr4j-cli`](tools/cli/README.md) | the `ladr4j` command: `index`, `search`, `serve`, `bench` |
| `ladr4j-bom` | bill of materials aligning the versions of every module |

<p align="right">(<a href="#readme-top">↑</a>)</p>

## Technical limitations

* The index is local to one node: a corpus is a directory opened by one process at a time, with one writer and any
  number of concurrent readers.
* Documents are added, replaced by id or deleted. A deleted document stays in the neighbor lists of others, ranked
  last, until a closer document displaces it or `Corpus.rebuildGraph()` runs.
* Comparing methods is fair on one Lucene segment: call `Corpus.forceMerge()` after a bulk load.
* Published results are measured on Quora only, with one embedding model on one machine class; `ladr4j bench` runs
  any BEIR dataset (`scifact` by default).
* The neighbor graph and the ordinal mapping are on the heap, about `n × (degree × 4 + 20)` bytes for `n` documents;
  vectors are stored as unquantized floats.
* Dimension, similarity, graph degree and vector indexes are fixed when a corpus is created; opening it with other
  values fails.
* LADR takes its seeds from BM25 on the rarest terms of the query. A query sharing no term with the corpus starts from
  HNSW matches if the corpus has an HNSW index and from a fixed spread of documents otherwise, which does not depend
  on the query.
* A very selective metadata filter leaves LADR fewer graph paths; below seeds × degree accepted documents it scores them
  all, which is exact.
* By default the adaptive variant uses 100 seeds, an expansion width of 32 and at most 16 rounds, and the graph has
  degree 32; the best settings depend on the corpus, and `ladr4j bench --sweep` measures them.
* `ladr4j-encoder-onnx` ships two presets (`MULTILINGUAL_E5_SMALL`, `BGE_SMALL_EN_V1_5`) and runs on the CPU.

<p align="right">(<a href="#readme-top">↑</a>)</p>

## Contributing

Contributions are welcome; see [`CONTRIBUTING.md`](CONTRIBUTING.md).

<p align="right">(<a href="#readme-top">↑</a>)</p>

## License

Distributed under the Apache License 2.0. See [`LICENSE`](LICENSE).

<p align="right">(<a href="#readme-top">↑</a>)</p>

## Contact

Project link: [https://github.com/mourtazaakil/ladr4j](https://github.com/mourtazaakil/ladr4j)

<p align="right">(<a href="#readme-top">↑</a>)</p>

[license-shield]: https://img.shields.io/github/license/mourtazaakil/ladr4j
[license-url]: LICENSE
[ci-shield]: https://img.shields.io/github/actions/workflow/status/mourtazaakil/ladr4j/ci.yml?branch=main&label=CI
[ci-url]: https://github.com/mourtazaakil/ladr4j/actions/workflows/ci.yml
[java-shield]: https://img.shields.io/badge/Java-21%2B-orange
[java-url]: https://openjdk.org
[paper-url]: https://doi.org/10.1145/3539618.3591715
