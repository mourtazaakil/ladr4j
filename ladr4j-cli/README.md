# ladr4j-cli

The `ladr4j` command-line tool. It is an application, not a library, and is not published to Maven Central.

## Build

```shell
./gradlew :ladr4j-cli:installDist
```

The launcher is `ladr4j-cli/build/install/ladr4j/bin/ladr4j`. It runs the JVM with `--add-modules jdk.incubator.vector`,
so that Lucene compares vectors with SIMD instructions.

## Options shared by the commands

| Option | Default | Meaning |
|---|---|---|
| `--model` | `MULTILINGUAL_E5_SMALL` | Embedding model, a preset of `ladr4j-encoder-onnx`. Use the model the corpus was indexed with. |
| `--cache` | `~/.cache/ladr4j` | Directory of downloaded models (and, for `bench`, of datasets, indexed corpora and encoded vectors). |
| `--corpus` | required | Directory of the corpus (`index`, `search`, `serve`). |
| `--graph-degree` | 32 | Neighbors per document in the graph (`index`, `search`, `serve`). A corpus can only be reopened with the degree it was created with. |
| `--vector-indexes` | `NEIGHBOR_GRAPH,HNSW` | Vector indexes the corpus maintains (`index`, `search`, `serve`), in any case: `NEIGHBOR_GRAPH` serves the LADR strategies, `HNSW` serves `HNSW_DENSE` and `RRF_HYBRID`. A corpus can only be reopened with the indexes it was created with; a corpus without `HNSW` is much cheaper to build. `bench` ignores it and builds one corpus for each approach (see `ladr4j bench`). |
| `--retriever` | `ADAPTIVE_LADR` | Retrieval strategy (`search`, `serve`): `BM25`, `EXACT_DENSE`, `HNSW_DENSE`, `RRF_HYBRID`, `PROACTIVE_LADR` or `ADAPTIVE_LADR`, in any case. |

`ladr4j --version` (and `--version` on any command) prints the tool name and version. Logs go to standard error. A failure is reported in one line on standard error, with a non-zero exit code.

## `ladr4j index`

Adds documents to a corpus, creating it if the directory does not exist. The input is a JSON Lines file, one object
per line: `id` and `text` are required, `metadata` is an optional object of string values. Blank lines are ignored,
and a document whose `id` is already in the corpus is replaced.

```json
{"id": "paris", "text": "Paris is the capital and largest city of France.", "metadata": {"source": "geography.md"}}
{"id": "everest", "text": "Mount Everest is the highest mountain above sea level."}
```

```shell
ladr4j index --corpus data/corpus --input documents.jsonl
```

| Option | Default | Meaning |
|---|---|---|
| `--input` | required | The JSON Lines file. |

The whole file is read and checked before the corpus is opened: a missing or unreadable file, or a malformed line
(reported with the file and the line number, for example a metadata value that is not a string), is an error that
creates or changes nothing. The documents are then encoded and added in batches of 1000, with progress on standard
output, and committed once; the command prints how many it indexed. An encoding or index failure midway may leave the
batches already added committed.

## `ladr4j search`

Prints the best passages for a query, one per line: rank, score, id and the first line of the text. Scores are
comparable within one query only.

```shell
ladr4j search --corpus data/corpus --limit 3 "What is the capital of France?"
```

```text
 1  0.9423  paris  Paris is the capital and largest city of France.
 2  0.8685  lucene  Apache Lucene is a search library that provides full-text indexing and BM25 ranking.
 3  0.8530  python  Python is a high-level programming language known for readability.
```

| Option | Default | Meaning |
|---|---|---|
| `--limit` | 5 | Maximum number of passages to print. |
| `--filter key=value` | none | Keep only the documents whose metadata maps `key` to `value`. Repeatable: several values for the same key accept a document that has any of them, different keys must all match. |

For example, passages from `geography.md` or `history.md` that are in English:

```shell
ladr4j search --corpus data/corpus --filter source=geography.md --filter source=history.md --filter lang=en "capital of France"
```

Values are compared exactly, as strings, with the `metadata` given to `ladr4j index`; a document without the key is
not accepted. A `--filter` without `=` or with an empty key is an error.

The corpus must exist: a mistyped directory is an error, not an empty corpus.

## `ladr4j serve`

Serves the corpus to any MCP-capable agent (Claude Desktop, Claude Code, IDEs) over standard input and output,
until the agent closes its end. The agent gets one tool, `search`, described in [`ladr4j-mcp`](../ladr4j-mcp).
Standard output carries the protocol, so the command prints nothing else there.

```shell
ladr4j serve --corpus data/corpus
```

Declare it in the agent, for example in Claude Desktop's `claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "ladr4j": {
      "command": "/path/to/ladr4j-cli/build/install/ladr4j/bin/ladr4j",
      "args": ["serve", "--corpus", "/path/to/corpus"]
    }
  }
}
```

or in Claude Code: `claude mcp add ladr4j -- /path/to/ladr4j serve --corpus /path/to/corpus`.

Only one process may have a corpus open at a time: stop `serve` before running `index` on the same corpus.

## `ladr4j bench`

Evaluates the six retrievers of `ladr4j-core` on a BEIR dataset and prints a Markdown table of quality
(nDCG@10, R@10, R@100), latency and documents scored per query. Latency comes twice, as p50 and p95: `search`, the
time to find and rank the hits without loading their stored documents, and the end-to-end time, which loads them too.

The vector indexes are optional, so the command builds two corpora from the same vectors and runs each method on the
one that holds what it needs, with the same queries, limit and machine:

| Corpus | Indexes | Directory under `<cache>/corpora` | Methods |
|---|---|---|---|
| Default | flat vectors and the neighbor graph | `<dataset>-<model>-<degree>-graph` | BM25, exact dense, both LADR strategies |
| HNSW | Lucene's HNSW graph, no neighbor graph | `<dataset>-<model>-hnsw` | Dense HNSW, Hybrid RRF |

This is a fair comparison of the lifecycle: LADR does not pay for HNSW, and HNSW does not pay for the neighbor graph.
The build report has one labeled block per corpus (indexing, merge, size on disk), so the cost of each approach is
visible side by side. The directory names include the index, so the corpora never collide with each other or with
corpora built before the indexes became optional (named `<dataset>-<model>-<degree>`), which are left alone.
Every text is encoded once: the vectors are kept in `<cache>/vectors/<dataset>-<model>.vectors`, so indexing the dataset
again, or a subset of it with `--queries`, never encodes a text again. The command reports how many vectors it encoded,
in how much time, and how many came from that file. Queries are encoded before the measurement: latencies are those of
retrieval only.

```shell
ladr4j bench --dataset scifact
```

It also takes `--model` and `--cache`, described above.

| Option | Default | Meaning |
|---|---|---|
| `--dataset` | `scifact` | BEIR dataset name. |
| `--split` | `test` | Split of the relevance judgments. |
| `--graph-degree` | 32 | Neighbors per document in the graph. |
| `--queries` | all | Evaluate only this many queries, the first ones by id, to keep a run short on a large dataset. |
| `--reindex` | off | Delete the corpora of this run (those the chosen methods need), and only them (directories under `<cache>/corpora`; anything else is refused), and build them again, so that each build is measured. Encoded vectors are kept, so rebuilding does not encode again. |
| `--merge` / `--no-merge` | `--merge` | Merge the index of each corpus into one segment after building it, and report the merge (wall time, CPU time, bytes written) in that corpus's build block. Comparing methods on several segments penalizes HNSW, which searches each segment's graph; the merge itself is costly because Lucene rebuilds the HNSW graph, so it is charged to the build. A reused corpus is not merged again: add `--reindex` to build, merge and measure. |
| `--documents` | all | Index only this many documents: every document judged for the kept queries, then a fixed sample of the others (the same count always picks the same documents; a larger count is a superset). Applied after `--queries`. Both corpora are stored apart (`...-n<count>-...`). |
| `--methods` | all | Run only these methods, comma-separated (`BM25`, `EXACT_DENSE`, `HNSW_DENSE`, `RRF_HYBRID`, `PROACTIVE_LADR`, `ADAPTIVE_LADR`, in any case). Only the corpora they need are opened, so `HNSW_DENSE` alone does not load the neighbor graph. With `--reindex`, only those corpora are deleted. Used to measure each method in its own JVM (see "Measuring under a memory limit"). |
| `--warmup` | 100 | Queries each method answers, unmeasured, before any method is measured. When `--queries` leaves queries out, these are queries that are not measured (the last ones by id); otherwise they are the first measured ones. Raise it to bring the page cache to a steady state. |
| `--limit` | 100 | Hits requested per query. Keep it at least 100 so that Recall@100 is meaningful. |
| `--sweep` | off | Run each method over a grid of its own parameters instead of its defaults, so that methods are compared as quality/latency curves (see below). |
| `--csv <file>` | none | Also write the results to this CSV file: `retriever`, one column per metric, `search p50 ms`, `search p95 ms`, `p50 ms`, `p95 ms`, `documents scored`, `disk reads KiB/query` (empty where the platform does not report it). |

The output starts with an environment line (Java version and vendor, processors, maximum heap, whether
`jdk.incubator.vector` is present, operating system and architecture). When a corpus is built, a build report follows for each corpus,
labeled with it, before the retrieval table. The documents are encoded once before the first build (the encoding line says how long it took), so each build reads the vectors from the cache and the two wall times compare the indexes alone. Each report gives indexing wall and CPU time, encoding time and vectors computed, peak heap, bytes written
(`n/a` where the platform does not report them), the same measures for the merge (unless `--no-merge`) and the size of the index on disk. When an existing corpus is reused, the
command says so and prints its size on disk only; add `--reindex` to measure the builds. Peak heap includes garbage not
yet collected, and bytes written counts what the process asked the kernel to write, Lucene merges included.

With `--documents`, the distractors are sampled, so absolute scores are higher than on the full corpus: compare methods
only on the same subset. A subset needs no new encoding once the full dataset has been encoded.

The first run downloads the dataset and the model and indexes the corpus (in batches of 1000, with progress); later runs with the same dataset, model and
degree reuse the indexes.

### Running on constrained hardware

To benchmark on a slow machine, constrain the process instead of buying one. The launcher reads `JAVA_OPTS` and
`LADR4J_OPTS` (both are passed to the JVM), and the `Environment` line of the output shows the effect (processors,
maximum heap). Set the variables before `taskset`, which takes a command, not an assignment.

| Constraint | Command | Simulates | Needs |
|---|---|---|---|
| One CPU | `taskset -c 0 ladr4j bench ...` | A single-core server or a small container | `taskset` |
| Heap limit | `LADR4J_OPTS="-Xmx512m" ladr4j bench ...` | A small JVM heap | nothing |
| Memory limit | cgroup, see below | A container with a memory limit (the process is killed when it exceeds it) | root |
| Cold cache | `echo 3 > /proc/sys/vm/drop_caches` before the run | The first query after a restart: the index is read from disk | root |

Combined, with one CPU, a 512 MiB heap and a 2 GiB memory limit on a cgroup v1 host (the memory limit counts the
heap, native memory of the encoder and the page cache):

```shell
echo 3 > /proc/sys/vm/drop_caches
mkdir /sys/fs/cgroup/memory/ladr4j
echo 2G > /sys/fs/cgroup/memory/ladr4j/memory.limit_in_bytes
bash -c 'echo $$ > /sys/fs/cgroup/memory/ladr4j/cgroup.procs
  exec env LADR4J_OPTS=-Xmx512m taskset -c 0 ladr4j bench --dataset scifact --queries 50 --reindex'
```

On a cgroup v2 host, create a directory under `/sys/fs/cgroup`, write the limit to its `memory.max` and the process
id to its `cgroup.procs`; with a systemd user session, `systemd-run --user --scope -p MemoryMax=2G ladr4j bench ...`
does the same. Only the cgroup v1 commands above were verified (as root, in a container where `systemd-run --user`
fails with "Failed to connect to bus"). On that setup, `scifact` with 50 queries ran with a 2 GiB limit and was
killed with 1 GiB, which is below the footprint of the encoder, so choose the limit above that of a first run.

To measure the methods when the index does not fit in memory, see [Measuring under a memory limit](../ladr4j-bench/README.md#measuring-under-a-memory-limit).

A constraint changes the numbers, so compare methods only under the same constraints, for every method, and say
which ones in the report. Encode the texts once without constraint (the vectors are cached), then constrain the runs
that measure the build and the queries: with the cache seeded, one CPU measures the index and not the encoder. Encoding
a dataset on one CPU is slow (`scifact`: several minutes).

### Parameter sweep

`--sweep` replaces the one row per method by a grid, one row per configuration, labeled with its parameters:
BM25 and exact dense search once; HNSW `candidates` in 10, 20, 50, 100, 200, 500; RRF hybrid `candidates` in 50, 100, 200, 500;
proactive LADR `seeds` in 10, 20, 50, 100, 200; adaptive LADR `seeds` in 10, 20, 50, 100 by `width` in 8, 16, 32
(for example `LADR, adaptive (seeds=20, width=16)`). Every configuration is warmed up before any is measured.

HNSW and RRF fetch `max(limit, candidates)` candidates, so with the default `--limit 100` a candidate count below 100
changes nothing. Those values are merged into one row at the limit (`candidates=100`) instead of being measured several
times; lower `--limit` to sweep below 100. Plot the CSV (`--csv sweep.csv`) as Recall@100 or nDCG@10 against p50 latency to
read each method's Pareto frontier.

```shell
ladr4j bench --dataset scifact --sweep --csv sweep.csv
```
