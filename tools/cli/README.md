# ladr4j-cli

The `ladr4j` command-line tool: `index`, `search`, `serve` (MCP) and `bench`. It is an application, not a library, and
is not published to Maven Central.

## Build

```shell
./gradlew :ladr4j-cli:installDist
export PATH="$PWD/tools/cli/build/install/ladr4j/bin:$PATH"
```

The launcher runs the JVM with `--add-modules jdk.incubator.vector` so that Lucene compares vectors with SIMD, and
reads `JAVA_OPTS` and `LADR4J_OPTS`. `ladr4j --version` prints the version; logs go to standard error; a failure is one
line on standard error with a non-zero exit code. Help texts are in `ladr4j-cli.properties`.

## Shared options

| Option | Default | Meaning |
|---|---|---|
| `--model` | `MULTILINGUAL_E5_SMALL` | Embedding model, a preset of [`ladr4j-encoder-onnx`](../../adapters/encoder-onnx); use the one the corpus was indexed with. |
| `--cache` | `~/.cache/ladr4j` | Directory of models and, for `bench`, of datasets, corpora and vectors. |
| `--corpus` | required | Corpus directory (`index`, `search`, `serve`). |
| `--graph-degree` | 32 | Neighbors per document; fixed when the corpus is created, and repeated for `search` and `serve`. |
| `--vector-indexes` | `NEIGHBOR_GRAPH,HNSW` | Indexes the corpus maintains: `NEIGHBOR_GRAPH` for the LADR strategies, `HNSW` for `HNSW_DENSE` and `RRF_HYBRID`; fixed when the corpus is created, and repeated for `search` and `serve` (`index`, `search`, `serve`; `bench` builds one corpus per index). |
| `--retriever` | `ADAPTIVE_LADR` | `BM25`, `EXACT_DENSE`, `HNSW_DENSE`, `RRF_HYBRID`, `PROACTIVE_LADR` or `ADAPTIVE_LADR` (`search`, `serve`). |

## Commands

`ladr4j index --corpus <dir> --input <file.jsonl>` adds documents, creating the corpus if needed. The input has one
JSON object per line: `id` and `text` are required, `metadata` is an optional object of string values; an existing `id`
is replaced. The file is checked before the corpus is opened, so a malformed line (reported with file and line number)
changes nothing. Documents are encoded and added in batches of 1000 and committed once.

```shell
ladr4j index --corpus data/corpus --input documents.jsonl
ladr4j search --corpus data/corpus --limit 3 --filter lang=en "What is the capital of France?"
ladr4j serve --corpus data/corpus
```

`ladr4j search` prints one passage per line: rank, score, id and the first line of the text. Scores are comparable
within one query only. `--limit` (default 5) bounds the passages; `--filter key=value` is repeatable: values of the
same key accept any of them, different keys must all match, compared exactly as strings. The corpus must exist.

`ladr4j serve` serves the corpus to MCP-capable agents over standard input and output, with the `search` tool of
[`ladr4j-mcp`](../../adapters/mcp). Only one process may have a corpus open, whichever command opens it: stop `serve` before
running `index` or `search`.
Declare it in Claude Desktop (`claude_desktop_config.json`) or Claude Code:

```json
{ "mcpServers": { "ladr4j": { "command": "/path/to/ladr4j", "args": ["serve", "--corpus", "/path/to/corpus"] } } }
```

```shell
claude mcp add ladr4j -- /path/to/ladr4j serve --corpus /path/to/corpus
```

## `ladr4j bench`

Evaluates the six retrievers on a BEIR dataset and prints a Markdown table of quality (nDCG@10, R@10, R@100), latency
(p50 and p95, search alone and end to end) and documents scored. Texts are encoded once and the vectors cached;
queries are encoded before the measurement. Method, tables and memory-limit procedure: [`ladr4j-bench`](../bench).

| Option | Default | Meaning |
|---|---|---|
| `--dataset`, `--split` | `scifact`, `test` | BEIR dataset and split of the judgments. |
| `--queries` | all | Evaluate only the first queries by id. |
| `--documents` | all | Index the documents judged for the kept queries plus a fixed sample of the others; compare methods on the same subset only. |
| `--reindex` | off | Delete the corpora of this run (under the cache only) and build them again, to measure each build. |
| `--merge` / `--no-merge` | `--merge` | Merge each corpus into one segment after building it, and report the merge. |
| `--methods` | all | Comma-separated methods to run; only their corpora are opened (one JVM per method for memory-limit runs). |
| `--warmup` | 100 | Queries per method before measuring: unmeasured ones when `--queries` leaves some out, else the first measured ones. |
| `--limit` | 100 | Hits per query; keep it at least 100 for Recall@100. |
| `--sweep` | off | One row per configuration instead of the defaults: HNSW `candidates` 10, 20, 50, 100, 200, 500; RRF `candidates` 50, 100, 200, 500; proactive `seeds` 10, 20, 50, 100, 200; adaptive `seeds` 10, 20, 50, 100 by `width` 8, 16, 32. BM25 and exact dense run once. HNSW and RRF fetch `max(limit, candidates)` hits. |
| `--csv <file>` | none | Also write the results as CSV, with the columns and cells of the table. |

```shell
ladr4j bench --dataset scifact --sweep --csv sweep.csv
```

## Limits

* One process may open a corpus at a time.
* The first `bench` run downloads the dataset and the model and builds the corpora; later runs reuse them.
* A constraint (`taskset -c 0`, `LADR4J_OPTS="-Xmx512m"`, a cgroup memory limit) changes the numbers: apply the same
  to every method and report it.
