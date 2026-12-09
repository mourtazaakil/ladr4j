# Design

`ladr4j` implements **LADR** (lexically accelerated dense retrieval) on Apache Lucene. This document describes how it
works and why. Measurements are in [`tools/bench/README.md`](../tools/bench/README.md).

## The LADR idea

Exhaustive dense retrieval scores every document against the query embedding: best quality, cost linear in the corpus.
LADR scores a small, well-chosen candidate set instead. BM25 finds **seed** documents cheaply; a graph of the nearest
neighbors of each document, computed at indexing time, leads from the seeds to the documents that are semantically
close to them. Relevant documents tend to be close to each other, so the neighborhood of good seeds holds most of what
an exhaustive search would return.

Two strategies explore the graph:

* **Proactive** (`ProactiveLadrRetriever`) scores the seeds and all their neighbors in one pass: predictable latency.
* **Adaptive** (`AdaptiveLadrRetriever`) scores the seeds, then repeatedly the neighbors of the current best
  documents, until those stop changing: higher quality, latency that depends on the query.

## Storage

A corpus (`core.corpus.Corpus`) is a directory:

```
<corpus>/
├── lucene/                   Lucene index
└── graph/graph-<gen>.ladr4j  neighbor graph at generation <gen>
```

Lucene stores the id, the text (indexed for BM25), the metadata (indexed for filters), the vector and an **ordinal** of
each document. Vectors are memory-mapped and compared with SIMD through Lucene. Lucene document ids change when
segments merge, so the graph is indexed by ordinal: a stable number assigned when a document is added, never reused,
stored with the document. When a reader is opened, the snapshot maps ordinals and Lucene ids both ways and each
Lucene id to its segment and vector.

`Corpus.Config.vectorIndexes` selects the structures a corpus maintains, recorded at creation and checked on open:
`NEIGHBOR_GRAPH` (the graph, explored by the LADR retrievers; the default) and `HNSW` (Lucene's HNSW graph, searched by
`HnswDenseRetriever` and `RrfHybridRetriever`). Without `HNSW`, the vector field uses a flat format
(`Lucene99FlatVectorsFormat`, registered as `Ladr4jFlat10`): raw floats and no graph, which makes indexing and merging
cheap. The graph is a fixed-degree list of neighbors per ordinal, written with a codec header and a checksum footer.

A commit is atomic. The graph file of generation `<gen>` is written and synced first; the Lucene commit then records
`<gen>`, the next ordinal and the corpus parameters (dimension, similarity, degree, vector indexes) in its commit user
data. On open, the generation of the last Lucene commit is loaded and any other graph file is deleted, so a crash
between the two steps leaves the previous, consistent state. Opening with parameters that differ from the stored ones
fails with a message naming the mismatch.

## Graph maintenance

**Insertion.** `Corpus.add` links new documents into the graph itself; Lucene's HNSW index is not involved. The call is
processed in sub-batches of 1024 documents, so a sub-batch sees the previous ones fully linked and memory stays bounded.
For each new document, in parallel:

1. Lexical seeds: the stored text is analyzed again; the ten rarest terms that occur in at least two documents are
   looked up, their postings are walked rarest first (at most 512 postings per term), and the first ten live, already
   linked documents become seeds. No score is computed. Seeds only have to land in the right region, because the next
   step ranks every candidate with the document's own vector. A document without a seed starts from sixteen linked
   documents spread evenly over the ordinals.
2. Graph exploration from the seeds with the document's vector, with the algorithm of `AdaptiveLadrRetriever`
   (shared code in `GraphSearch`), an expansion width equal to the degree and at most sixteen rounds.
3. Exact join: documents of one sub-batch cannot reach each other through the graph yet, so each is compared with all
   the others and the candidates are merged with those of step 2.

Each document keeps its `degree` best candidates. Then, on the writer thread, every new document is offered to each of
its neighbors: it fills a free slot or replaces the farthest neighbor. Similarity is symmetric, so the score of an
offer is known already; the graph caches the worst score of each full list and rejects a worse offer without reading
a vector.

**Deletion.** A deleted document is never returned or scored, and exploration does not pass through it. It stays in the
lists of its neighbors, ranked last, until a closer document displaces it or the graph is rebuilt. Deleting documents
invalidates the cached worst scores, so the next offer to a list holding a deleted neighbor is accepted.

**Merge.** `Corpus.forceMerge()` merges the index into one segment and commits. Ordinals survive merges, so the graph
needs no update. With `HNSW`, Lucene rebuilds the HNSW graph of every merged segment; flat vectors are copied.

**Rebuild.** `Corpus.rebuildGraph()` inserts every live document again in ordinal order and drops deleted documents
from the graph. Lists not yet rebuilt keep their content, so concurrent searches never see empty lists.

## Query path

A `Retriever` answers a `Request` (query, limit, optional `Filter`) with a `Response` (hits and statistics: seeds,
documents scored, iterations, duration, and the search duration, which stops before the stored documents are loaded).

* **Seeds.** The LADR retrievers run BM25 on the rarest terms of the query only: those found in at most 5% of the
  documents, ten at most, and always the rarest. A frequent term behaves like a stopword here: it makes BM25 walk long
  postings lists without telling regions apart. A query that is not a plain list of terms (phrases, synonyms from a
  custom analyzer) is searched as a whole.
* **Exploration.** The candidates are ranked with the query vector, as in the exhaustive search. A visited set, sparse
  in the number of candidates, avoids rescoring.
* **Fallbacks.** If the narrowed query finds nothing, the whole query is searched. If that finds nothing, the seeds come
  from the HNSW index when the corpus has one, and otherwise from documents spread over the ordinals, as many as seeds
  are requested.
* **Filters.** BM25 and HNSW hand the filter to Lucene. Exact search and LADR evaluate it once into a bit set. When the
  filter accepts fewer documents than LADR would score anyway (seeds times degree), LADR scores them all.

## Ports and adapters

`core` depends on Lucene, the OpenTelemetry API, the SLF4J API and JSpecify only. The public API lives in two exported
packages, `core.corpus` (`Corpus`, `VectorIndex`, `Document`, `Encoder`) and `core.retrieval` (the retrievers,
`Request`, `Response`, `Hit`, `Filter`); `retrieval` depends on `corpus`, never the reverse. Everything else is in
`core.internal.*`, which `module-info.java` does not export, except `core.internal.util` (argument checks) to the
ladr4j modules that use it.

* The `Encoder` port turns text into vectors (`encodeQuery`, `encodePassages`, `dimension`, `similarity`); the core
  never depends on an implementation: `OnnxEncoder` runs a model locally, `Langchain4jEncoder` and `SpringAiEncoder`
  reuse the embedding model of an application.
* Six `Retriever` implementations share one interface (`Bm25Retriever`, `ExactDenseRetriever`, `HnswDenseRetriever`,
  `RrfHybridRetriever`, `ProactiveLadrRetriever`, `AdaptiveLadrRetriever`), so that they are compared on equal terms
  and swapped by configuration. Each has a static factory `of(Corpus)` and, when it has parameters, `of(Corpus, Config)`.
* LADR needs the text of the query for BM25, so the integrations plug in at the retriever level
  (`Ladr4jContentRetriever` for LangChain4j, `Ladr4jDocumentRetriever` for Spring AI), not at the vector store level.
  `Ladr4jMcpServer` exposes one `search` tool to MCP agents.
* `ladr4j-bench` loads BEIR datasets and measures retrievers. `ladr4j-cli` assembles everything into `ladr4j index`,
  `search`, `serve` and `bench`. `ladr4j bench` builds one corpus per set of vector indexes, so that LADR does not pay for
  HNSW nor HNSW for the graph.

## Memory and concurrency

| Structure | Size | Where |
|---|---|---|
| Vectors | `n × dimension × 4` bytes, plus Lucene's HNSW graph if enabled | Lucene, memory-mapped, off-heap |
| Neighbor graph | `n × degree × 4` bytes, plus `n × 4` for the cached worst scores | on-heap |
| Ordinal, segment and vector mappings | about `n × 16` bytes | on-heap, per open snapshot |

One writer, many readers: writes are serialized by the corpus and retrievers are thread-safe. A search works on a
**snapshot**: a Lucene reader, its ordinal mapping and the graph as of that reader, acquired and released through a
Lucene `ReferenceManager`. A neighbor list is immutable once published; an update replaces the whole list, so a
concurrent search sees the old list or the new one, never a mix. Per-query structures are sized to the work, not to the
corpus; a filter adds one bit per document.

## Telemetry

The libraries depend on the OpenTelemetry API only; without an SDK every call is a no-op. `Corpus.Config.withOpenTelemetry` takes
an instance; the default is the global instance when one is registered (as the Java agent does) and a no-op
otherwise. `ladr4j` never registers a global instance. Names are in `internal.telemetry.TelemetryNames`; the
instrumentation scope is `io.github.mourtazaakil.ladr4j`.

| Kind | Name | Attributes |
|---|---|---|
| Span | `ladr4j.retrieve` | `ladr4j.retriever`, `ladr4j.limit`, `ladr4j.hits`, `ladr4j.seeds`, `ladr4j.scored`, `ladr4j.iterations` |
| Histogram | `ladr4j.retrieve.duration` (`s`) | `ladr4j.retriever`, `error.type` on failure |
| Histogram | `ladr4j.retrieve.scored` (`{document}`) | `ladr4j.retriever` |
| Counter | `ladr4j.corpus.documents.added`, `ladr4j.corpus.documents.deleted` | |
| Histogram | `ladr4j.corpus.commit.duration`, `ladr4j.corpus.graph.duration`, `ladr4j.corpus.merge.duration` (`s`) | |

A failed retrieval records the exception on its span, sets the status to `ERROR` and still records its duration.
Retriever names are `bm25`, `dense-exact`, `dense-hnsw`, `hybrid-rrf`, `ladr-proactive` and `ladr-adaptive`.
