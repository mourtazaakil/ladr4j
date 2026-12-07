# ladr4j-encoder-onnx

An `Encoder` for `ladr4j` that runs a Hugging Face sentence-embedding model locally, on the CPU, with
[ONNX Runtime](https://onnxruntime.ai) and the Hugging Face [tokenizers](https://github.com/huggingface/tokenizers)
library (through DJL). No server, no API key.

## Dependency

Gradle:

```kotlin
implementation("io.github.mourtazaakil:ladr4j-encoder-onnx:<version>")
```

Maven:

```xml
<dependency>
  <groupId>io.github.mourtazaakil</groupId>
  <artifactId>ladr4j-encoder-onnx</artifactId>
  <version>VERSION</version>
</dependency>
```

Requires Java 21.

## Example

```java
try (OnnxEncoder encoder = OnnxEncoder.open(Model.MULTILINGUAL_E5_SMALL)) {
    float[] query = encoder.encodeQuery("What is the capital of France?");
    List<float[]> passages = encoder.encodePassages(List.of(
            "Paris is the capital and largest city of France.",
            "Mount Everest is the highest mountain above sea level."));
}
```

The first call downloads the model (about 450 MB for the multilingual preset) into the cache; later calls reuse it.
An encoder holds native resources: close it, and share one instance between threads rather than opening several.

To use your own model, point to a directory that contains `model.onnx` and `tokenizer.json`:

```java
var config = new OnnxEncoder.Config(
        Pooling.MEAN, true, "", "", 256, 16, VectorSimilarityFunction.DOT_PRODUCT);
OnnxEncoder encoder = OnnxEncoder.open(Path.of("/models/my-model"), config);
```

The ONNX model must have the inputs `input_ids` and `attention_mask` (and optionally `token_type_ids`), and its first
output must hold one `float` vector per token, shaped `[batch, tokens, dimension]`.

## Presets

Each preset is pinned to a commit of its Hugging Face repository, and each file is verified against a SHA-256.

| `Model` | Repository | Dimension | Pooling | Query prefix | Passage prefix |
|---|---|---|---|---|---|
| `MULTILINGUAL_E5_SMALL` | `intfloat/multilingual-e5-small` | 384 | mean | `query: ` | `passage: ` |
| `BGE_SMALL_EN_V1_5` | `BAAI/bge-small-en-v1.5` | 384 | CLS | `Represent this sentence for searching relevant passages: ` | none |

Both presets normalize vectors, truncate at 512 tokens, run passages in batches of 32 and use `DOT_PRODUCT`.

## Configuration

`OnnxEncoder.Config` is a record with `withX(...)` methods.

| Component | Meaning |
|---|---|
| `pooling` | `MEAN` (average of the real tokens) or `CLS` (first token) |
| `normalize` | Scale vectors to unit length |
| `queryPrefix`, `passagePrefix` | Text put in front of queries and passages; empty for none |
| `maxTokens` | Truncation length in tokens, special tokens included |
| `batchSize` | Passages per inference; larger is faster and uses more memory |
| `similarity` | Lucene similarity; use `DOT_PRODUCT` with normalized vectors |

## Cache

`open(Model)` stores files in `<user.home>/.cache/ladr4j/models/<repository>/<revision>/`; use
`open(Model, Path)` to choose another directory. Downloads use the JDK `HttpClient` (and the JVM's default proxy
settings), go to a temporary file in the target directory and are moved atomically into place only once the SHA-256
matches, so a file in the cache is always complete and verified.

## Native libraries

Both native libraries ship inside the jars; nothing is downloaded for CPU inference.

* ONNX Runtime extracts its library from `com.microsoft.onnxruntime` to a temporary directory when first used.
* The tokenizers library (`ai.djl.huggingface:tokenizers`) extracts `libtokenizers` from its jar to
  `~/.djl.ai/tokenizers/` on first use. Set the `DJL_CACHE_DIR` environment variable to change that location.

Supported platforms are those of both libraries: Linux (x86-64, aarch64), macOS (aarch64) and Windows (x86-64, tokenizers
side).

## Thread-safety

An encoder is safe for concurrent use. `close()` must not be called while another thread is encoding.
