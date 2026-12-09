# Contributing

## Layout

| Path | Content |
|---|---|
| `core/` | `ladr4j-core`: corpus, neighbor graph, retrievers, telemetry; exported packages `core.corpus` and `core.retrieval` |
| `adapters/encoder-onnx/` | `ladr4j-encoder-onnx`: `Encoder` running a Hugging Face model with ONNX Runtime |
| `adapters/langchain4j/`, `adapters/spring-ai/` | LangChain4j and Spring AI integrations |
| `adapters/mcp/` | `ladr4j-mcp`: MCP server exposing a corpus as a `search` tool |
| `tools/cli/` | `ladr4j-cli`: the `ladr4j` command; help texts in `ladr4j-cli.properties` |
| `tools/bench/` | `ladr4j-bench`: BEIR datasets, metrics and the benchmark runner |
| `bom/` | `ladr4j-bom`: aligned versions of every module |
| `build-logic/` | Gradle convention plugins shared by the modules |
| `docs/` | design |

## Development

```sh
./gradlew build          # compile, Spotless check, Error Prone, NullAway, Javadoc, tests, coverage
./gradlew spotlessApply  # format the sources
./gradlew javadoc        # Javadoc alone, with -Xdoclint:all
```

A JDK 21 or later is required; the Gradle wrapper provides the rest. The sources compile to Java 21 bytecode. CI
(`.github/workflows/ci.yml`) runs `./gradlew build` on JDK 21 and 25. Tests that need a model or a dataset download it
once into `~/.cache/ladr4j`.

## Conventions

* Files stay under about 300 lines, folders hold 3 to 12 files, and a function does one thing.
* The public surface is minimal: only what callers use is public; everything else is private to its module.
* The first sentence of a Javadoc comment fits on one line and is in the present tense.
* No magic values: a named constant, with a comment saying why it has that value.
* No prose in code: user-facing text (help texts, reports, tool descriptions) lives in `.properties` resource bundles.
* Errors fail early, with an inline one-sentence message next to the check naming the input, the value and what was
  expected.
* Tests cover behavior users rely on; every fix comes with the test that would have caught it.
* Code, comments and docs are in American English.
* Every package is `@NullMarked` (JSpecify) in its `package-info.java`; Error Prone and NullAway run with `-Xlint:all -Werror`.
* Spotless (palantir-java-format) formats the code.
* Only `core.corpus` and `core.retrieval` are exported; shared code lives in `core.internal.*`, which `module-info.java`
  does not export, except `core.internal.util` (argument checks) to the ladr4j modules that use it.
* Names follow the JDK and Lucene: `AdaptiveLadrRetriever`, `Bm25Retriever`, `dimension()`; factories are `of`, `open`
  or `create`; configuration is an immutable `Config` record nested in the type it configures.
* I/O failures surface as `UncheckedIOException`; `Optional` is a return type only.
* Dependencies are mature and compatible with Apache 2.0, versions live in `gradle/libs.versions.toml`, and libraries
  depend on APIs (`opentelemetry-api`, `slf4j-api`), never on implementations.
* Tests (JUnit Jupiter, AssertJ) run on small real corpora, without mocking types the project owns or asserting exact
  scores or timings.

## Commits

[Conventional Commits](https://www.conventionalcommits.org/): `type(scope): description`, with the types `feat`, `fix`, `refactor`, `perf`, `test`, `docs`, `build`, `ci` and `chore`, the optional scopes `core`, `onnx`, `langchain4j`, `spring-ai`, `mcp`, `bench` and `cli`, and an imperative, lowercase description. One concern per commit.

## Releases

The `Release` workflow publishes to Maven Central when a GitHub release `v<version>` is published; set `version` in
`gradle.properties` to the tag without its `v` on `main` first. Repository secrets: `MAVEN_CENTRAL_USERNAME`,
`MAVEN_CENTRAL_PASSWORD`, `SIGNING_IN_MEMORY_KEY`, `SIGNING_IN_MEMORY_KEY_PASSWORD`.

## Security

Never commit secrets, corpora, datasets, models or benchmark outputs. Report vulnerabilities privately, as described in [`SECURITY.md`](SECURITY.md).
