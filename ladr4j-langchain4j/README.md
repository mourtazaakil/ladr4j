# ladr4j-langchain4j

[LangChain4j](https://docs.langchain4j.dev) integration for `ladr4j`:

* `Ladr4jContentRetriever` exposes any `ladr4j` `Retriever` (BM25, dense, hybrid, LADR) as a LangChain4j
  `ContentRetriever`, for `RetrievalAugmentor` and `AiServices`.
* `Langchain4jEncoder` lets a `Corpus` use any LangChain4j `EmbeddingModel` to encode documents and queries.

## Dependency

Gradle:

```kotlin
implementation("io.github.mourtazaakil:ladr4j-langchain4j:<version>")
```

Maven:

```xml
<dependency>
  <groupId>io.github.mourtazaakil</groupId>
  <artifactId>ladr4j-langchain4j</artifactId>
  <version>VERSION</version>
</dependency>
```

Requires Java 21 and `dev.langchain4j:langchain4j-core` 1.24 or later (declared as an API dependency). The jar has no
`module-info` because `langchain4j-core` is not a named module; its automatic module name is
`io.github.mourtazaakil.ladr4j.langchain4j`.

## Example

`AiServices` comes from `dev.langchain4j:langchain4j` and the chat model from a model integration such as
`dev.langchain4j:langchain4j-open-ai`; both are yours to add, `ladr4j-langchain4j` depends only on
`langchain4j-core`.

```java
interface Assistant {

    String chat(String message);
}

EmbeddingModel embeddingModel = ...; // any LangChain4j embedding model
ChatModel chatModel = ...; // any LangChain4j chat model
Path path = Path.of("corpus");

// Keep the corpus open for the life of the application, and close it when the application stops.
Corpus corpus = Corpus.open(path, Corpus.Config.of(Langchain4jEncoder.of(embeddingModel)));
corpus.add(List.of(Document.of("paris", "Paris is the capital of France")));
corpus.commit();

ContentRetriever contentRetriever = Ladr4jContentRetriever.of(AdaptiveLadrRetriever.of(corpus), 5);
Assistant assistant = AiServices.builder(Assistant.class)
        .chatModel(chatModel)
        .contentRetriever(contentRetriever)
        .build();

String answer = assistant.chat("What is the capital of France?");
```

The corpus and the embedding model stay owned by you: the assistant uses the corpus for every question, so close the
corpus only when the application stops.

## Mapping

Each hit becomes a LangChain4j `Content`:

| Where | Key | Value |
|---|---|---|
| `Content.textSegment().text()` | | the text of the document |
| `Content.textSegment().metadata()` | the keys of the document metadata | their values |
| `Content.textSegment().metadata()` | `Ladr4jContentRetriever.DOCUMENT_ID` (`document_id`) | the id of the document |
| `Content.metadata()` | `ContentMetadata.SCORE` | the score, as a `Double` |
| `Content.metadata()` | `ContentMetadata.EMBEDDING_ID` | the id of the document |

Contents are ordered most relevant first. Scores are comparable within one query only; their scale depends on the
retriever, which is why there is no minimum-score option.

## Configuration

| Factory | Meaning |
|---|---|
| `Ladr4jContentRetriever.of(retriever)` | at most `DEFAULT_LIMIT` (3) contents per query |
| `Ladr4jContentRetriever.of(retriever, limit)` | at most `limit` contents per query |
| `Langchain4jEncoder.of(model)` | compares vectors with `DEFAULT_SIMILARITY` (`COSINE`) |
| `Langchain4jEncoder.of(model, similarity)` | compares vectors with `similarity` |

LangChain4j does not say whether an embedding model returns unit-length vectors, so the encoder defaults to cosine
similarity, which is always correct. Pass `VectorSimilarityFunction.DOT_PRODUCT` when you know the model normalizes its
output (most sentence-embedding models do): it is faster and gives the same ranking. The similarity is fixed when a
corpus is created; reopening it with another one fails.

The encoder embeds queries and passages the same way. For a model that expects prefixes (such as E5), implement
`Encoder` directly or use `ladr4j-encoder-onnx`.

## Thread-safety

Both classes are thread-safe if the wrapped retriever and embedding model are, which holds for every retriever of
`ladr4j-core`.
