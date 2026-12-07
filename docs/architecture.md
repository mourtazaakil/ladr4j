# Architecture

`ladr4j` is a Java implementation of LADR (Lexically-Accelerated Dense Retrieval) on top of Apache Lucene,
with ready-to-use integrations for LangChain4j, Spring AI and the Model Context Protocol.

LADR is described in:
Hrishikesh Kulkarni, Sean MacAvaney, Nazli Goharian, Ophir Frieder.
*Lexically-Accelerated Dense Retrieval.* SIGIR 2023.

## 1. The idea in one paragraph

Exhaustive dense retrieval scores every document against the query embedding: best quality, linear cost.
LADR replaces "every document" with a small, well-chosen candidate set.
BM25 finds *seed* documents cheaply. A *k-nearest-neighbour graph* of document embeddings, computed once at indexing time,
gives the documents that are semantically close to those seeds. Only the seeds and their neighbourhood are scored densely.
Because relevant documents tend to be close to each other, the candidate set contains most of what an exhaustive search would find.

Two strategies explore the graph:

* **Proactive**: score the seeds and all their neighbours, in one pass. Predictable latency.
* **Adaptive**: score the seeds, then repeatedly score the neighbours of the current top-*c* documents,
  until the top-*c* stops changing. Higher quality, latency that depends on the query.

## 2. Modules

```
ladr4j/
├── build-logic/            Gradle convention plugins shared by every module
├── ladr4j-bom/             Bill of materials: one version for every ladr4j artifact
├── ladr4j-core/            Corpus, graph, retrievers, telemetry. Depends on Lucene only.
├── ladr4j-encoder-onnx/    Encoder running a Hugging Face model locally with ONNX Runtime
├── ladr4j-langchain4j/     Ladr4jContentRetriever and Langchain4jEncoder
├── ladr4j-spring-ai/       Ladr4jDocumentRetriever, SpringAiEncoder and Spring Boot auto-configuration
├── ladr4j-mcp/             MCP server exposing the corpus as tools to any agent
├── ladr4j-bench/           BEIR datasets, IR metrics and JMH benchmarks
└── ladr4j-cli/             Single executable: index, search, serve (MCP), bench
```

Dependency graph (arrows point to dependencies):

```
ladr4j-cli ──► ladr4j-mcp ─────┐
     │                         ├──► ladr4j-core ◄── ladr4j-langchain4j
     ├──────► ladr4j-bench ────┤        ▲
     └──────► ladr4j-encoder-onnx ──────┘   ◄── ladr4j-spring-ai
```

`ladr4j-core` never depends on an encoder implementation: the encoder is an interface, and the user chooses
`OnnxEncoder` (local model), `Langchain4jEncoder` or `SpringAiEncoder` (reuse the embedding model already configured in their application).

## 3. Core concepts (`ladr4j-core`)

| Package | Types | Responsibility |
|---|---|---|
| `corpus` | `Corpus`, `Corpus.Config`, `Document` | The facade: open a directory, add and delete documents, commit, create retrievers. |
| `encoder` | `Encoder` | Turns text into vectors. `encodeQuery(String)`, `encodePassages(List<String>)`, `dimension()`. |
| `retriever` | `Retriever`, `Request`, `Response`, `Hit`, six implementations | Answers a `Request` (text, limit, filter) with a `Response` (hits and execution statistics). |
| `graph` | `Graph`, `GraphBuilder`, `ExactGraphBuilder`, `HnswGraphBuilder` | The k-nearest-neighbour graph of documents, and how it is built. |
| `vector` | `Vectors`, `Similarity` | Ordinal-addressed storage of document vectors and the similarity function. |
| `telemetry` | `Telemetry`, `TelemetryNames`, `TelemetryAttributes` | OpenTelemetry spans and metrics. |
| `internal.*` | Lucene fields, storage formats, heaps | Implementation details, not API. |

### 3.0 Public API surface

The public API is the smallest set of types a user needs. Everything else is package-private or lives in an
`internal` package. Each library module has a `module-info.java` that exports its API packages only, so the
compiler enforces the boundary on the module path; on the class path, `internal` packages are excluded from the
Javadoc and carry no compatibility guarantee.

### 3.1 Retrievers

All retrievers implement the same interface, so the benchmark compares them on equal terms and an application can swap them by configuration.

| Retriever | Candidates scored | Role |
|---|---|---|
| `Bm25Retriever` | lexical index | Baseline, and LADR's seed source |
| `ExactDenseRetriever` | every document | Quality ceiling of dense retrieval |
| `HnswDenseRetriever` | Lucene HNSW graph | What everyone uses in production |
| `RrfHybridRetriever` | BM25 ∪ HNSW, fused by Reciprocal Rank Fusion | The common "hybrid search" |
| `ProactiveLadrRetriever` | seeds + their neighbours | LADR, one pass |
| `AdaptiveLadrRetriever` | seeds + iterative expansion | LADR, until convergence |

`Response` carries statistics (seeds, documents scored, iterations, duration per phase).
The benchmark and the telemetry read them from the same source.

### 3.2 Identity: ordinals

Lucene document ids change when segments merge, so they cannot address the graph.
Every document receives a dense, stable **ordinal** (`0..n-1`) when it is added.
The graph and the vectors are arrays indexed by ordinal; the Lucene index stores the ordinal as a doc value
to go from a BM25 hit to the graph, and as an indexed point to go from a final ordinal back to the stored document.

### 3.3 Storage layout

```
<corpus>/
├── lucene/                  Lucene index: id, text (BM25), ordinal, metadata, optional HNSW vectors
├── vectors-<gen>.ladr4j     Vectors of the documents added in generation <gen> (append-only, memory-mapped)
├── graph-<gen>.ladr4j       Snapshot of the neighbour graph at generation <gen>
└── deletions-<gen>.ladr4j   Bitset of deleted ordinals at generation <gen>
```

Every file has a header (magic, format version, dimension or degree) and a checksum footer.
A commit is atomic: the files of generation `<gen>` are written and synced first,
then the Lucene commit records `<gen>` in its commit user data. On open, `Corpus` reads the generation from the last
Lucene commit, so a crash between the two steps leaves the previous, consistent generation in place.
Files of older generations are deleted once no open reader uses them.

### 3.4 Memory

| Structure | Size | Where |
|---|---|---|
| Vectors | `n × dimension × 4` bytes | memory-mapped, off-heap, paged by the OS |
| Graph | `n × degree × 4` bytes | on-heap, mutable for incremental updates |
| Deletions | `n / 8` bytes | on-heap |

Example: 1 M documents, 384 dimensions, degree 32 → 1.5 GB of vectors (off-heap), 128 MB of graph (heap).
The benchmark reports these numbers for every configuration.

### 3.5 Incremental updates

Adding a document:

1. assign the next ordinal, encode the text, append the vector;
2. find its nearest neighbours **with LADR itself** (its own text gives BM25 seeds, the graph gives candidates);
3. write its neighbour list, then offer it as a neighbour to each of those neighbours
   (it replaces their weakest edge if it is closer).

No HNSW index is needed to keep the graph up to date. Deleting a document marks its ordinal deleted:
it is skipped during retrieval but still used as a path through the graph, until a compaction rebuilds the graph.

### 3.6 Concurrency

One writer, many readers. Retrievers are thread-safe and lock-free on the read path: a search works on an immutable
snapshot (Lucene `SearcherManager` + the generation of vectors, graph and deletions captured with it).
Per-query scratch structures (visited set, heaps) are allocated per call and sized to the work, not to the corpus.

### 3.7 Performance

* Similarity uses Lucene's `VectorUtil`, which uses SIMD through the Panama Vector API when the JVM is started
  with `--add-modules jdk.incubator.vector`. The CLI and the Docker image do it by default.
* Vectors are read straight from memory-mapped files, without copying the corpus to the heap.
* The visited set is a sparse bitset: its cost depends on the number of candidates, not on the corpus size.
* `ExactGraphBuilder` parallelises the all-pairs computation in cache-friendly blocks; `HnswGraphBuilder` uses Lucene's HNSW for corpora where all-pairs is too slow.

## 4. Telemetry

Libraries depend on the OpenTelemetry **API** only. Without an SDK, every call is a no-op.
`Telemetry.of(OpenTelemetry)` accepts an instance; the default is `GlobalOpenTelemetry`, which picks up the
OpenTelemetry Java agent or Spring Boot's OpenTelemetry support automatically.

| Kind | Name | Attributes |
|---|---|---|
| Span | `ladr4j.retrieve` | `ladr4j.retriever`, `ladr4j.limit` |
| Span | `ladr4j.retrieve.seed` / `.expand` / `.score` / `.fetch` | phase-specific counts |
| Histogram | `ladr4j.retrieve.duration` (s) | `ladr4j.retriever` |
| Histogram | `ladr4j.retrieve.candidates` | `ladr4j.retriever` |
| Counter | `ladr4j.corpus.documents.added` / `.deleted` | |
| Histogram | `ladr4j.corpus.commit.duration` (s) | |

The `ladr4j-cli` executable ships the OpenTelemetry SDK with autoconfiguration, configured through the standard `OTEL_*` environment variables.

## 5. Integrations

| Module | Entry point | What the user writes |
|---|---|---|
| `ladr4j-langchain4j` | `Ladr4jContentRetriever` | `RetrievalAugmentor` / `AiServices.builder(...).contentRetriever(...)` |
| `ladr4j-spring-ai` | `Ladr4jDocumentRetriever` + auto-configuration | `ladr4j.corpus.path=...` in `application.yml`, then `RetrievalAugmentationAdvisor` |
| `ladr4j-mcp` | MCP server, stdio and streamable HTTP | one line in the agent's MCP configuration |

LADR needs the **text** of the query for BM25, not only its vector. Integrations therefore plug in at the
retriever level (`ContentRetriever`, `DocumentRetriever`), not at the vector store level.

## 6. Build and quality

* Gradle (Kotlin DSL) with a version catalog and convention plugins in `build-logic`: a module's build file declares only its dependencies.
* Java 21 bytecode (the Lucene 10 baseline), tested on Java 21 and 25.
* Spotless (palantir-java-format), Error Prone, NullAway, `-Xlint:all -Werror`, `-Xdoclint:all`.
* JUnit Jupiter, AssertJ, JaCoCo; JMH for microbenchmarks.
* GitHub Actions: build, test, Javadoc and dependency review on every pull request; Dependabot for updates.
* Releases to Maven Central (signed), and a container image for `ladr4j-cli` built with Jib (no Dockerfile).
