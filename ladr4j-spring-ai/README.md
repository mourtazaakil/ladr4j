# ladr4j-spring-ai

[Spring AI](https://docs.spring.io/spring-ai/reference/) integration for `ladr4j`:

* `Ladr4jDocumentRetriever` exposes any `ladr4j` `Retriever` (BM25, dense, hybrid, LADR) as a Spring AI
  `DocumentRetriever`, for the modular RAG components such as `RetrievalAugmentationAdvisor`.
* `SpringAiEncoder` lets a `Corpus` use any Spring AI `EmbeddingModel` to encode documents and queries.
* A Spring Boot auto-configuration creates the corpus, the retriever and the document retriever from `ladr4j.*`
  properties.

## Dependency

Gradle:

```kotlin
implementation("io.github.mourtazaakil:ladr4j-spring-ai:<version>")
```

Maven:

```xml
<dependency>
  <groupId>io.github.mourtazaakil</groupId>
  <artifactId>ladr4j-spring-ai</artifactId>
  <version>VERSION</version>
</dependency>
```

Requires Java 21, Spring AI 2.1 (`spring-ai-rag`, declared as an API dependency) and, for the auto-configuration,
Spring Boot 4.2. Spring Boot is optional: the two adapters work in any Spring application. The jar has no `module-info`
because Spring AI is not published as named modules; its automatic module name is
`io.github.mourtazaakil.ladr4j.spring.ai`.

## Example with Spring Boot

`application.yml`:

```yaml
ladr4j:
  corpus:
    path: /var/lib/my-app/corpus
```

With an `EmbeddingModel` bean and a chat model (both from a Spring AI model starter) in the application, the
auto-configured `Corpus` is filled once, and the `ChatClient` answers with the retrieved documents as context:

```java
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    ApplicationRunner demo(Corpus corpus, Ladr4jDocumentRetriever documentRetriever, ChatClient.Builder builder) {
        return arguments -> {
            corpus.add(List.of(io.github.mourtazaakil.ladr4j.core.Document.of("paris", "Paris is the capital of France")));
            corpus.commit();

            ChatClient chatClient = builder.defaultAdvisors(RetrievalAugmentationAdvisor.builder()
                            .documentRetriever(documentRetriever)
                            .build())
                    .build();
            String answer = chatClient.prompt().user("What is the capital of France?").call().content();
            System.out.println(answer);
        };
    }
}
```

The corpus is closed, and its pending changes committed, when the application context closes.

## Example without Spring Boot

```java
try (Corpus corpus = Corpus.open(path, Corpus.Config.of(SpringAiEncoder.of(embeddingModel)))) {
    DocumentRetriever documentRetriever = Ladr4jDocumentRetriever.of(AdaptiveLadrRetriever.of(corpus), 5);
    List<Document> documents = documentRetriever.retrieve(new Query("What is the capital of France?"));
}
```

## Auto-configuration

`Ladr4jAutoConfiguration` is active when `ladr4j.corpus.path` is set. It defines the following beans, each only if the
application has not defined a bean of the same type:

| Bean type | Created from |
|---|---|
| `Encoder` | a `SpringAiEncoder` around the application's `EmbeddingModel` |
| `Corpus` | the `ladr4j.corpus.*` properties and the `Encoder` |
| `Retriever` | the `ladr4j.retriever.*` properties and the `Corpus` |
| `Ladr4jDocumentRetriever` | the `Retriever` and `ladr4j.retriever.limit` |

The application must define an `EmbeddingModel` bean, or its own `Encoder` bean. If it defines neither, it fails to
start: an auto-configuration cannot reliably tell whether a model bean will exist (that depends on the order of the
model starters' auto-configurations), and silently running without retrieval would hide the mistake.

### Properties

| Property | Default | Meaning |
|---|---|---|
| `ladr4j.corpus.path` | none | Directory of the corpus, created if missing. Enables the auto-configuration |
| `ladr4j.corpus.similarity` | `COSINE` | Lucene similarity: `COSINE`, `DOT_PRODUCT`, `EUCLIDEAN` or `MAXIMUM_INNER_PRODUCT`. Use `DOT_PRODUCT` only if the model normalizes its vectors. Fixed when the corpus is created. Ignored if the application defines its own `Encoder` bean, which then decides the similarity |
| `ladr4j.corpus.graph-degree` | `32` | Maximum neighbors per document in the graph; higher improves LADR's recall at the cost of memory and indexing time. Fixed when the corpus is created |
| `ladr4j.corpus.vector-indexes` | `NEIGHBOR_GRAPH` | Comma-separated vector indexes the corpus maintains: `NEIGHBOR_GRAPH` (the LADR strategies), `HNSW` (`HNSW_DENSE` and `RRF_HYBRID`). Fixed when the corpus is created. A strategy whose index is missing fails the startup |
| `ladr4j.corpus.encoding-batch-size` | `32` | Documents encoded per call to the embedding model |
| `ladr4j.retriever.strategy` | `ADAPTIVE_LADR` | `BM25`, `EXACT_DENSE`, `HNSW_DENSE`, `RRF_HYBRID`, `PROACTIVE_LADR` or `ADAPTIVE_LADR` |
| `ladr4j.retriever.limit` | `4` | Documents returned per query by the `Ladr4jDocumentRetriever` |
| `ladr4j.retriever.seed-count` | unset | BM25 results used as seeds (`PROACTIVE_LADR`, `ADAPTIVE_LADR`). Unset: the default of the chosen strategy (`100` for both) |
| `ladr4j.retriever.expansion-width` | unset | Best documents whose neighbors are explored (`ADAPTIVE_LADR`). Unset: `32` |
| `ladr4j.retriever.max-iterations` | unset | Maximum exploration rounds (`ADAPTIVE_LADR`). Unset: `16` |
| `ladr4j.retriever.candidate-count` | unset | Candidates per search (`HNSW_DENSE`, `RRF_HYBRID`). Unset: the default of the chosen strategy (`100` for both) |
| `ladr4j.retriever.rank-constant` | unset | Constant of the reciprocal rank fusion (`RRF_HYBRID`). Unset: `60` |

Invalid values fail the startup. A retriever parameter that is unset keeps the default of the chosen strategy, as
defined by the `Config.defaults()` of its `ladr4j-core` class; parameters of a strategy other than the chosen one are
ignored. The properties do not ship configuration metadata for IDE completion: the Spring Boot
configuration processor does not build under the project's `-Werror`.

## Mapping

Each hit becomes a Spring AI `Document` with the id, the text and the metadata of the `ladr4j` document, and the score
of the hit in `Document.getScore()`. Documents are ordered most relevant first. Scores are comparable within one query
only; their scale depends on the retriever, which is why there is no similarity threshold option.

## Encoder similarity

Spring AI does not say whether an embedding model returns unit-length vectors, so `SpringAiEncoder.of(model)` compares
vectors with cosine similarity, which is always correct. Pass `VectorSimilarityFunction.DOT_PRODUCT` to
`SpringAiEncoder.of(model, similarity)` when you know the model normalizes its output: it is faster and gives the same
ranking. The encoder embeds queries and passages the same way; for a model that expects prefixes, implement `Encoder`
directly.

## Thread-safety

All classes are thread-safe if the wrapped retriever and embedding model are, which holds for every retriever of
`ladr4j-core`.
