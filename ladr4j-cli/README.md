# ladr4j-cli

The `ladr4j` command-line tool. It is an application, not a library, and is not published to Maven Central.

## Build

```shell
./gradlew :ladr4j-cli:installDist
```

The launcher is `ladr4j-cli/build/install/ladr4j/bin/ladr4j`. It runs the JVM with `--add-modules jdk.incubator.vector`,
so that Lucene compares vectors with SIMD instructions.

## `ladr4j bench`

Evaluates the six retrievers of `ladr4j-core` on a BEIR dataset and prints a Markdown table of quality
(nDCG@10, R@10, R@100), latency (p50, p95) and documents scored per query.
Queries are encoded once before the measurement: latencies are those of retrieval, and the mean encoding time is
reported separately.

```shell
ladr4j bench --dataset scifact
```

| Option | Default | Meaning |
|---|---|---|
| `--dataset` | `scifact` | BEIR dataset name. |
| `--split` | `test` | Split of the relevance judgments. |
| `--model` | `MULTILINGUAL_E5_SMALL` | Embedding model, a preset of `ladr4j-encoder-onnx`. |
| `--cache` | `~/.cache/ladr4j` | Directory of downloaded datasets and models, and of indexed corpora. |
| `--graph-degree` | 32 | Neighbors per document in the graph. |
| `--queries` | all | Evaluate only this many queries, the first ones by id, to keep a run short on a large dataset. |

The first run downloads the dataset and the model and indexes the corpus; later runs with the same dataset, model and
degree reuse the index.
