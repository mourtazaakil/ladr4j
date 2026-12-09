# ladr4j-core

The heart of `ladr4j`: a `Corpus` stored in Apache Lucene, its neighbor graph, and six `Retriever` implementations,
LADR's two variants among them. It depends on Lucene, the OpenTelemetry API, the SLF4J API and JSpecify only;
embeddings come from an `Encoder` you provide.

## Dependency

```kotlin
implementation("io.github.mourtazaakil:ladr4j-core:<version>")
```

```xml
<dependency>
  <groupId>io.github.mourtazaakil</groupId>
  <artifactId>ladr4j-core</artifactId>
  <version>VERSION</version>
</dependency>
```

Requires Java 21. Run the JVM with `--add-modules jdk.incubator.vector` so that Lucene compares vectors with SIMD.

## Example

```java
Encoder encoder = ...; // OnnxEncoder from ladr4j-encoder-onnx, or an adapter to your embedding model

try (Corpus corpus = Corpus.open(Path.of("data/corpus"), Corpus.Config.of(encoder))) {
    corpus.add(List.of(
            Document.of("paris", "Paris is the capital and largest city of France.", Map.of("lang", "en")),
            Document.of("everest", "Mount Everest is the highest mountain above sea level.")));
    corpus.commit();

    Retriever retriever = AdaptiveLadrRetriever.of(corpus);
    Response response = retriever.retrieve(Request.of("What is the capital of France?", 5));
}
```

Adding a document whose id already exists replaces it. `commit()` makes changes durable; `close()` commits pending
changes. One thread writes at a time; any number of threads retrieve concurrently, each on a consistent snapshot.

## Retrievers

Every retriever has a static factory `of(Corpus)`, and `of(Corpus, Config)` when it has parameters.

| Retriever | Candidates scored | Needs | Parameters (`Config`) and defaults |
|---|---|---|---|
| `Bm25Retriever` | lexical index | | none |
| `ExactDenseRetriever` | every document | | none |
| `HnswDenseRetriever` | Lucene HNSW graph | `HNSW` | `candidateCount` 100 |
| `RrfHybridRetriever` | BM25 and HNSW, fused by Reciprocal Rank Fusion | `HNSW` | `candidateCount` 100, `rankConstant` 60 |
| `ProactiveLadrRetriever` | BM25 seeds and their neighbors, one pass | `NEIGHBOR_GRAPH` | `seedCount` 100 |
| `AdaptiveLadrRetriever` | BM25 seeds, then the neighbors of the best documents until they stop changing | `NEIGHBOR_GRAPH` | `seedCount` 100, `expansionWidth` 32, `maxIterations` 16 |

The "needs" column names the `Corpus.VectorIndex` the corpus must maintain (see [Configuration](#configuration)); a
factory throws `IllegalArgumentException` for a corpus that lacks it. When BM25 finds no seed (a query with no word in
common with the corpus), both LADR variants take their seeds from the HNSW index if the corpus has one, and otherwise
from a fixed spread of documents over the corpus, a starting point that does not depend on the query. Each `Response` carries its hits and `Statistics`: seeds, documents scored, iterations, duration, and the part of that duration spent before the stored documents of the hits were loaded (`searchDuration`).

## Filters

A `Filter` restricts a request to the documents whose metadata match it; every retriever honors it.

```java
Filter filter = Filter.allOf(Filter.equal("tenant", "acme"), Filter.anyOf("lang", List.of("en", "fr")));
Response response = retriever.retrieve(Request.of("refund policy", 5).withFilter(filter));
```

Values are compared exactly. The filter is evaluated once per request into a bit set. LADR takes its seeds among the
accepted documents and explores the graph through accepted documents only, so a very selective filter leaves it fewer
paths: when few documents match, `ExactDenseRetriever` is as fast and exact.

## Configuration

`Corpus.Config.of(encoder)` returns the defaults; `withX(...)` methods return modified copies.

| Parameter | Default | Meaning |
|---|---|---|
| `encoder` | (required) | Turns documents and queries into vectors. Its dimension and similarity are recorded at the first commit. |
| `graphDegree` | 32 | Neighbors per document. Higher improves LADR's recall, at `4 × (degree + 1)` bytes per document. Recorded at the first commit; ignored without `NEIGHBOR_GRAPH`. |
| `vectorIndexes` | `{NEIGHBOR_GRAPH}` | The structures the corpus maintains, set with `withVectorIndexes(first, others...)`: `NEIGHBOR_GRAPH` for the LADR retrievers, `HNSW` (Lucene's HNSW index) for `HnswDenseRetriever` and `RrfHybridRetriever`. Without `HNSW`, vectors are stored flat (raw floats, no graph), which makes indexing and merging much cheaper; without `NEIGHBOR_GRAPH`, no graph is built or written. Recorded at the first commit. |
| `encodingBatchSize` | 32 | Documents per call to the encoder. |
| `analyzer` | `StandardAnalyzer` | Analyzer of the BM25 index; use a language-specific one for non-English text. |
| `openTelemetry` | `GlobalOpenTelemetry.get()` | Destination of spans and metrics; a no-op without an SDK. |

Opening an existing corpus with a different dimension, similarity, vector indexes or (with a neighbor graph) degree fails
immediately. A corpus created before the vector indexes became optional holds both.

## Telemetry

Each retrieval emits a `ladr4j.retrieve` span and duration and scored-documents histograms; the corpus counts added
and deleted documents and times commits. See [the architecture](../docs/architecture.md#4-telemetry) for every name.
