# Architecture

`ladr4j` is a Java implementation of LADR (Lexically-Accelerated Dense Retrieval) on top of Apache Lucene,
with ready-to-use integrations for LangChain4j, Spring AI and the Model Context Protocol.

LADR is described in:
Hrishikesh Kulkarni, Sean MacAvaney, Nazli Goharian, Ophir Frieder.
*Lexically-Accelerated Dense Retrieval.* SIGIR 2023.

## 1. The idea in one paragraph

Exhaustive dense retrieval scores every document against the query embedding: best quality, linear cost.
LADR replaces "every document" with a small, well-chosen candidate set.
BM25 finds *seed* documents cheaply. A *k-nearest-neighbor graph* of document embeddings, computed once at indexing time,
gives the documents that are semantically close to those seeds. Only the seeds and their neighborhood are scored densely.
Because relevant documents tend to be close to each other, the candidate set contains most of what an exhaustive search would find.

Two strategies explore the graph:

* **Proactive**: score the seeds and all their neighbors, in one pass. Predictable latency.
* **Adaptive**: score the seeds, then repeatedly score the neighbors of the current top-*c* documents,
  until the top-*c* stops changing. Higher quality, latency that depends on the query.

## 2. Modules

```
ladr4j/
├── build-logic/                Gradle convention plugins shared by every module
├── bom/                        ladr4j-bom: one version for every ladr4j artifact
├── core/                       ladr4j-core: corpus, neighbor graph, retrievers, telemetry; depends on Lucene only
├── adapters/
│   ├── encoder-onnx/           ladr4j-encoder-onnx: Encoder running a Hugging Face model locally with ONNX Runtime
│   ├── langchain4j/            ladr4j-langchain4j: Ladr4jContentRetriever and Langchain4jEncoder
│   ├── spring-ai/              ladr4j-spring-ai: Ladr4jDocumentRetriever, SpringAiEncoder, Spring Boot auto-configuration
│   └── mcp/                    ladr4j-mcp: MCP server exposing the corpus as a tool to any agent
└── tools/
    ├── bench/                  ladr4j-bench: BEIR datasets, IR metrics and a benchmark runner
    └── cli/                    ladr4j-cli: single executable: index, search, serve (MCP), bench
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

## 3. Core (`ladr4j-core`)

### 3.1 Public API

The public API is the smallest set of types a user needs. It lives in one package,
`io.github.mourtazaakil.ladr4j.core`, as Lucene's `search` package holds its queries and their results.
Everything else lives in `internal` packages, which `module-info.java` does not export.

| Type | Responsibility |
|---|---|
| `Corpus`, `Corpus.Config`, `Corpus.VectorIndex` | Open a directory; add, update and delete documents; commit; merge into one segment; rebuild the graph. `Config.vectorIndexes` chooses which vector structures the corpus maintains. |
| `Document` | A passage to index: id, text, metadata. |
| `Encoder` | Turns text into vectors: `encodeQuery(String)`, `encodePassages(List<String>)`, `dimension()`, `similarity()`. |
| `Retriever` | Answers a `Request` (query, limit, filter) with a `Response` (hits and statistics). |
| `Request`, `Response`, `Hit`, `Filter` | The values a retriever exchanges. |
| Six `Retriever` implementations | See below. |

Each implementation has a static factory, `of(Corpus)`, and, when it has parameters,
`of(Corpus, Config)` with a nested `Config` record.

| Retriever | Candidates scored | Role |
|---|---|---|
| `Bm25Retriever` | lexical index | Baseline, and LADR's seed source |
| `ExactDenseRetriever` | every document | Quality ceiling of dense retrieval |
| `HnswDenseRetriever` | Lucene HNSW graph | What most production systems use |
| `RrfHybridRetriever` | BM25 and HNSW, fused by Reciprocal Rank Fusion | The common "hybrid search" |
| `ProactiveLadrRetriever` | seeds and their neighbors | LADR, one pass |
| `AdaptiveLadrRetriever` | seeds, then iterative expansion | LADR, until convergence |

Each retriever needs a vector index of the corpus (see 3.2): `HnswDenseRetriever` and `RrfHybridRetriever` need
`HNSW`, the two LADR retrievers need `NEIGHBOR_GRAPH`, and its `of` factory throws `IllegalArgumentException` for a
corpus that lacks it. All six implement the same interface, so the benchmark compares them on equal terms (each on a corpus that maintains only the indexes it needs, see 6) and an application swaps them by configuration.
`Response` carries statistics (seeds, candidates scored, iterations, duration, and the search duration, which stops
before the stored documents of the hits are loaded; each retriever takes both measures at the same two points):
the benchmark and the telemetry read them from the same source.

### 3.2 What Lucene stores, what ladr4j adds

Lucene stores each document: its id, its text (indexed for BM25), its metadata (indexed for filters),
its vector and its **ordinal**. Vectors are memory-mapped, off-heap, and compared with SIMD instructions.
`ladr4j` does not duplicate them.

A corpus maintains the structures listed in `Corpus.Config.vectorIndexes`, which are recorded when it is created and
checked each time it is opened:

* `HNSW`: Lucene's HNSW graph over the vectors, which only `HnswDenseRetriever` and `RrfHybridRetriever` search. It is
  the most expensive part of indexing and merging.
* `NEIGHBOR_GRAPH`: the structure `ladr4j` adds, the **neighbor graph**, a fixed-degree list of nearest neighbors per
  document, which the LADR retrievers explore.

Without `HNSW`, the vector field is stored with a *flat* format: the raw floats, with no graph. It is Lucene's
`Lucene99FlatVectorsFormat` under the name `Ladr4jFlat10`, registered as a service (in `module-info.java` and in
`META-INF/services`) so that Lucene finds it again when it reads a segment. Its reader does not search: nothing
searches this field through Lucene, exact search and graph exploration read the vectors directly. With `HNSW`, the
codec is Lucene's default one, unchanged. The default is `NEIGHBOR_GRAPH` alone, which is all that exact search, BM25
and LADR need.

Lucene document ids change when segments merge, so they cannot address the graph. Every document receives a
stable **ordinal** when it is added (`0, 1, 2, ...`, never reused). The graph is indexed by ordinal.
When a reader is opened, `ladr4j` builds the two-way mapping between ordinals and Lucene document ids
(about 12 bytes per document, linear time), so that BM25 hits lead to the graph and graph nodes lead to vectors.

### 3.3 Storage layout

```
<corpus>/
├── lucene/                    Lucene index
└── graph/
    └── graph-<gen>.ladr4j     Neighbor graph at generation <gen> (the directory stays empty without NEIGHBOR_GRAPH)
```

The graph file has a Lucene codec header (format name and version) and a checksum footer, verified on load.
A commit is atomic: the graph of generation `<gen>` is written and synced first, then the Lucene commit records
`<gen>`, the next ordinal and the corpus parameters (dimension, similarity, degree, vector indexes) in its commit user data.
A corpus without `NEIGHBOR_GRAPH` writes no graph file. A commit that records no vector indexes was written before they
became optional, and its corpus holds both.
On open, `Corpus` loads the generation recorded by the last Lucene commit and deletes any other graph file,
so a crash between the two steps leaves the previous, consistent state. Opening a corpus with parameters that differ
from the stored ones fails immediately with a message naming the mismatch; the degree is ignored without a neighbor graph.

### 3.4 Graph maintenance

**Insertion.** The graph links its own new documents (*self-insertion*); Lucene's HNSW index is not used. A corpus
without `NEIGHBOR_GRAPH` skips this step altogether, and keeps no graph in memory.
A call to `Corpus.add` is processed in sub-batches of 1024 documents, so that a sub-batch sees the previous ones fully
linked and memory stays bounded whatever the size of the call. For each new document of a sub-batch, in parallel on the
common fork-join pool:

1. *Lexical seeds.* The stored text is analyzed again by the corpus analyzer; its distinct terms are looked up in the
   index (the document frequencies of a snapshot are cached, which is exact because a snapshot never changes), and the
   ten rarest terms that occur in at least two documents are kept. The postings of those terms, rarest first, are walked
   (at most 512 postings per term) and the first ten live documents that are already linked become the seeds. No
   score is computed and no query is run. The order of the postings is good enough: the seeds only have to land in the
   right region of the vector space, since the exploration below ranks every candidate with the document's own vector,
   and a rare term is shared by documents about the same thing. The known bias is that postings are in index order, so
   a term that is read only partly yields the oldest documents first. Replacing BM25 scoring (Lucene's
   `MoreLikeThis`) by this walk cut the indexing of the Quora neighbor graph (50,000 documents) from 20.5 s to 13.1 s of
   wall time, with the same LADR quality.
   A document with no seed, because no term leads to a linked document, starts from sixteen already-linked documents
   evenly spread over the ordinals, so that every document gets neighbors. A query with no lexical seed meets the same
   case: the LADR retrievers then start from HNSW matches if the corpus has an HNSW index, and otherwise from the same kind of spread
   (as many documents as seeds are requested), which does not depend on the query. It is a baseline, to be replaced by
   entry points chosen from the vectors.
2. *Graph exploration* from the seeds with the document's own vector: the algorithm of `AdaptiveLadrRetriever`, with an
   expansion width equal to the graph degree and at most sixteen rounds. The code is shared with the retrievers
   (`GraphSearch`).
3. *Exact join inside the sub-batch.* The documents of a sub-batch cannot reach each other through the graph yet, so
   each one is compared to all the others; these candidates are merged with the exploration's.

Each document keeps its `degree` best candidates, itself excluded. Then, on the writer thread, every new document is
offered to each of its neighbors: it fills a free slot, or replaces the farthest neighbor if it is closer. A similarity
function is symmetric, so the score of an offer is known already. The graph keeps in memory the worst score of each full
list, and rejects an offer worse than that without reading a vector; only an accepted offer re-ranks the list, which
reads its vectors. The graph stays close to an exact k-nearest-neighbor graph without ever recomputing it.

**Deletion.** A deleted document is never returned and never scored. It stays in the lists of its neighbors until a
closer document displaces it or the graph is rebuilt. A list is re-ranked on every accepted offer, and a deleted
neighbor ranks last; deleting documents makes the cached worst scores unknown, so that the next offer to a list that
holds a deleted neighbor is accepted. Exploration does not pass through it.

**Merge.** Lucene merges segments in the background as documents are added. With `HNSW` enabled it rebuilds the HNSW
graph of each merged segment, which is the most expensive part of a build; flat vectors are only copied. Searching one segment is faster than searching several, so
`Corpus.forceMerge()` merges the index into a single segment and commits. Ordinals are stored with each document and
survive merges, so the neighbor graph needs no update; the merge also drops deleted documents from the index.
It suits read-mostly corpora and benchmarks, which charge its cost to the build.

**Rebuild.** `Corpus.rebuildGraph()` inserts every live document again, in ordinal order, with the same algorithm,
and drops deleted documents from the graph. A list that is not rebuilt yet keeps its previous content, so retrievals
running meanwhile are not left with empty lists. Useful after a bulk import or many deletions.

### 3.5 Memory

| Structure | Size | Where |
|---|---|---|
| Vectors | `n × dimension × 4` bytes, plus Lucene's HNSW graph if enabled | Lucene, memory-mapped, off-heap |
| Neighbor graph | `n × degree × 4` bytes, plus `n × 4` for the worst scores the writer caches | on-heap |
| Ordinal mapping | about `n × 12` bytes | on-heap, per open snapshot |

Example: 1 M documents, 384 dimensions, degree 32 → 1.5 GB of vectors (off-heap, paged by the OS),
128 MB of graph and 12 MB of mapping (heap). The benchmark reports these numbers for every configuration.

### 3.6 Concurrency

One writer, many readers. Writes are serialized by the corpus; retrievers are thread-safe.
A search works on a **snapshot**: a Lucene reader, its ordinal mapping, and the graph as of that reader,
acquired and released through a Lucene `ReferenceManager`. A neighbor list is immutable once published:
an update replaces the whole list, so a concurrent search sees either the old list or the new one, never a mix.
Per-query structures (visited set, heaps) are sized to the work, not to the corpus; a filter adds one bit per document.

### 3.7 Performance

* Vector comparisons go through Lucene, which uses SIMD through the Panama Vector API when the JVM runs with
  `--add-modules jdk.incubator.vector`. The CLI launcher does it by default.
* The visited set is a sparse bitset: its cost depends on the number of candidates, not on the corpus size.
* BM25 and HNSW search hand a filter to Lucene. Exact search and LADR evaluate it once per request into a bitset
  (one bit per document) and check each candidate in constant time. When a filter accepts fewer documents than LADR
  would score anyway (seeds × degree), LADR scores them all: the result is exact, and cheaper than exploring a graph
  whose paths mostly cross rejected documents.
* Query seeds come from the rarest terms of the query. `AdaptiveLadrRetriever` and `ProactiveLadrRetriever` run their
  BM25 seed search on the terms found in at most 5% of the documents, the ten rarest at most, and always the rarest
  term, so that a query made only of frequent terms still has seeds. A frequent term behaves like a stopword here: the
  exploration ranks candidates with the query vector, so seeds only have to land in the right region, and a frequent
  term makes BM25 walk long postings lists without telling regions apart. If the narrowed query finds nothing, the
  search falls back to the whole query, then to HNSW or the spread. A query that is not a plain list of terms (a phrase
  or synonyms from a custom analyzer) is searched as a whole. `Bm25Retriever` and `RrfHybridRetriever` still score every
  term. On the full Quora query set (10,000 queries, two interleaved runs), adaptive LADR (seeds=10, width=8) went from
  nDCG@10 0.8756 to 0.8763 and Recall@100 from 0.9825 to 0.9837; the seed stage from 750 to 280 microseconds, the median
  latency from 1.90 to 1.49 ms and the 95th percentile from 3.2 to 1.9 ms. Proactive LADR stayed within 0.0005 nDCG@10.
  The price is paid by queries whose terms are all frequent: the seeds then come from the rarest of those terms alone,
  which cost proactive LADR a little quality on 73 of the 10,000 queries. The 5% limit was chosen on Quora.
* Graph construction searches the neighbors of new documents in parallel; only the final update of the lists is sequential.
  An offer that cannot enter a full list is rejected from a cached score, without reading any vector.

## 4. Telemetry

Libraries depend on the OpenTelemetry **API** only. Without an SDK, every call is a no-op.
`Corpus.Config.withOpenTelemetry(OpenTelemetry)` accepts an instance. The default is the global instance when one is
registered, as the OpenTelemetry Java agent does, and a no-op otherwise; `ladr4j` never registers a global instance.
The Spring Boot auto-configuration passes the application's `OpenTelemetry` bean.
All names live in `internal.telemetry.TelemetryNames`; the instrumentation scope is `io.github.mourtazaakil.ladr4j`.

| Kind | Name | Unit | Attributes |
|---|---|---|---|
| Span | `ladr4j.retrieve` | | `ladr4j.retriever`, `ladr4j.limit`, `ladr4j.hits`, `ladr4j.seeds`, `ladr4j.scored`, `ladr4j.iterations` |
| Histogram | `ladr4j.retrieve.duration` | `s` | `ladr4j.retriever`, `error.type` on failure |
| Histogram | `ladr4j.retrieve.scored` | `{document}` | `ladr4j.retriever` |
| Counter | `ladr4j.corpus.documents.added` | `{document}` | |
| Counter | `ladr4j.corpus.documents.deleted` | `{document}` | |
| Histogram | `ladr4j.corpus.commit.duration` | `s` | |
| Histogram | `ladr4j.corpus.graph.duration` | `s` | |
| Histogram | `ladr4j.corpus.merge.duration` | `s` | |

A failed retrieval records the exception on its span, sets the span status to `ERROR` and still records its duration.
Retriever names are `bm25`, `dense-exact`, `dense-hnsw`, `hybrid-rrf`, `ladr-proactive` and `ladr-adaptive`.

To collect the telemetry of the `ladr4j-cli` executable, attach the OpenTelemetry Java agent (`JAVA_OPTS=-javaagent:...`):
it registers the global instance, configured through the standard `OTEL_*` environment variables.

## 5. Integrations

| Module | Entry point | What the user writes |
|---|---|---|
| `ladr4j-langchain4j` | `Ladr4jContentRetriever` | `RetrievalAugmentor` / `AiServices.builder(...).contentRetriever(...)` |
| `ladr4j-spring-ai` | `Ladr4jDocumentRetriever` + auto-configuration | `ladr4j.corpus.path=...` in `application.yml`, then `RetrievalAugmentationAdvisor` |
| `ladr4j-mcp` | MCP server over standard input and output | one entry in the agent's MCP configuration, running `ladr4j serve` |

LADR needs the **text** of the query for BM25, not only its vector. Integrations therefore plug in at the
retriever level (`ContentRetriever`, `DocumentRetriever`), not at the vector store level.

## 6. Build and quality

* Gradle (Kotlin DSL) with a version catalog and convention plugins in `build-logic`: a module's build file declares only its dependencies.
* Java 21 bytecode (the Lucene 10 baseline), tested on Java 21 and 25.
* Spotless (palantir-java-format), Error Prone, NullAway, `-Xlint:all -Werror`, `-Xdoclint:all`.
* JUnit Jupiter, AssertJ, JaCoCo; BEIR datasets for end-to-end quality and latency (`ladr4j bench`).
* `ladr4j bench` builds two corpora from the same vectors, a default one (flat vectors and neighbor graph: BM25, exact dense, LADR) and an HNSW one (no neighbor graph: dense HNSW, hybrid RRF), and runs each method on the corpus that has what it needs, so that no approach pays the build, merge and storage cost of an index it does not use. Its report gives one build block per corpus.
* GitHub Actions: build, test and Javadoc on JDK 21 and 25 for every pull request; Dependabot for updates.
* Releases to Maven Central (signed), published by a workflow when a GitHub release is created.
