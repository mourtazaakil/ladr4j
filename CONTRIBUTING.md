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

* Files stay under about 300 lines and a package holds 3 to 12 files. A function does one thing, a class has one reason
  to change.
* The public surface is minimal: only `core.corpus` and `core.retrieval` are exported; shared code lives in
  `core.internal.*`, which `module-info.java` does not export. Visibility is package-private by default.
* Every package is `@NullMarked` (JSpecify) in its `package-info.java`; NullAway and Error Prone run with
  `-Xlint:all -Werror`. Spotless (palantir-java-format) formats the code. No wildcard imports, no Lombok.
* No magic values: a named constant, with a comment saying why it has that value. Defaults live in `Config.defaults()`.
* No prose in code: help texts and messages are in `.properties` resource bundles.
* Names follow the JDK and Lucene: an implementation is named by what distinguishes it then the concept it implements
  (`AdaptiveLadrRetriever`), acronyms are words (`Bm25Retriever`), accessors are nouns (`dimension()`), factories are
  `of`, `open` or `create`, configuration is an immutable `Config` record nested in the type it configures.
* Public API has Javadoc whose first sentence says, in the present tense and on one line, what the element does;
  private helpers have one line. Every package has a `package-info.java`.
* Errors fail early, with a message naming the input, the value and what was expected; messages start with a lowercase
  letter. I/O failures surface as `UncheckedIOException`; `Optional` is a return type only.
* Dependencies are mature and compatible with Apache 2.0, versions live in `gradle/libs.versions.toml`, and libraries
  depend on APIs (`opentelemetry-api`, `slf4j-api`), never on implementations.
* Tests (JUnit Jupiter, AssertJ) check behavior users rely on, on small real corpora, without mocking types the project
  owns, exact floating-point scores or timings. Every fix comes with the test that would have caught it.
* A change to the query or indexing path is compared with `ladr4j bench` before and after.
* American English everywhere: `neighbor`, `behavior`.

## Commits

[Conventional Commits](https://www.conventionalcommits.org/): `type(scope): description`, with an imperative, lowercase
description and a body that says why. Types: `feat`, `fix`, `refactor`, `perf`, `docs`, `test`, `build`, `chore`.
Scopes: `core`, `onnx`, `langchain4j`, `spring-ai`, `mcp`, `bench`, `cli`. One concern per commit, each leaving the
build green.

Never commit secrets, corpora, datasets, models or benchmark outputs.

## Releases

The `Release` workflow publishes to Maven Central (group `io.github.mourtazaakil`) when a GitHub release with the tag
`v<version>` is published; the version is the tag without its `v`, and `version` in `gradle.properties` is set to it on
`main` first. The workflow reads the repository secrets `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`,
`SIGNING_IN_MEMORY_KEY` and `SIGNING_IN_MEMORY_KEY_PASSWORD`. Pull-request builds need none of them.

## Security

Report vulnerabilities privately, as described in [`SECURITY.md`](SECURITY.md).
