# Conventions

This document is normative. Every module, package, type, member and file in `ladr4j` follows it.
A change that breaks a rule here either fixes the code or amends this document in the same pull request.

## 1. Naming

### 1.1 Idiomatic Java

Names follow the conventions of the JDK and of the libraries `ladr4j` builds on (Lucene, LangChain4j, Spring):
an implementation is named by what distinguishes it, followed by the concept it implements,
as `ArrayList` implements `List` and `BM25Similarity` extends `Similarity`.

| Concept (interface) | Implementations |
|---|---|
| `Retriever` | `Bm25Retriever`, `ExactDenseRetriever`, `HnswDenseRetriever`, `RrfHybridRetriever`, `ProactiveLadrRetriever`, `AdaptiveLadrRetriever` |
| `Encoder` | `OnnxEncoder`, `Langchain4jEncoder`, `SpringAiEncoder` |
| `Metric` | `NdcgMetric`, `RecallMetric`, `MrrMetric` |

Adapters to a third-party interface use `Ladr4j` as the distinguishing part:
`Ladr4jContentRetriever` (LangChain4j), `Ladr4jDocumentRetriever` (Spring AI),
`Ladr4jAutoConfiguration` and `Ladr4jProperties` (Spring Boot).

Acronyms are written as words: `Bm25Retriever`, `HnswDenseRetriever`, `OnnxEncoder`, never `BM25Retriever` or `ONNXEncoder`.

### 1.2 Symmetry

Names that play the same role have the same shape.
If one variant is `ProactiveLadrRetriever`, the other is `AdaptiveLadrRetriever`, not `LadrAdaptiveRetriever`.
If one record is `Request`, its counterpart is `Response`.
If one method is `encodeQuery`, its counterpart is `encodePassages`.

### 1.3 Modules and packages

* A module is named `ladr4j-<name>`.
* A module's root package is the base package followed by `<name>`, with `-` replaced by `.`:
  `ladr4j-encoder-onnx` → `io.github.mourtazaakil.ladr4j.encoder.onnx`.
* A package groups one concept and is named with a singular noun (`graph`, `telemetry`).
  The public API of a module may live in its root package when it is small and cohesive, as in `ladr4j-core`.
* The public API is the smallest set of types a user needs. Visibility is as narrow as possible:
  package-private by default, `public` only when another package or module needs the type.
* Code that is not public API but must be shared across packages lives under an `internal` package
  (`io.github.mourtazaakil.ladr4j.core.internal.lucene`). It is not exported by `module-info.java`,
  is excluded from the Javadoc, and may change in any release.

### 1.4 Types and members

* Configuration is an immutable `record` named `Config`, nested in the type it configures:
  `AdaptiveLadrRetriever.Config`. It validates itself in its compact constructor and offers
  `Config.defaults()` plus `withX(...)` methods.
* Value types are `record`s. Classes are `final` unless designed for extension.
* Factories are static methods named `of(...)`, `open(...)` or `create(...)`; constructors of
  public types are private when a factory exists.
* Methods are verbs (`retrieve`, `encodePassages`, `commit`); accessors are nouns (`dimension()`, `size()`), never `getX()`.

## 2. Constants and strings

* No literal number or string in code, except `0`, `1`, `-1` and `""` used for their arithmetic or structural meaning.
* Every other value is a named constant, declared once, in the type that owns the concept:
  * Lucene field names → `internal.lucene.Fields`.
  * Span, metric and attribute names → `telemetry.TelemetryNames`, `telemetry.TelemetryAttributes`.
  * Default parameter values → `Config.defaults()` of the type they configure, backed by `DEFAULT_*` constants.
  * File names and format versions → the type that reads and writes the file.
* User-facing messages are built in one place per type (a private static method), never duplicated.
* Format strings used once are written inline, so that Error Prone can check them against their arguments.

## 3. Nullness and errors

* Every package is annotated `@NullMarked` (JSpecify) in its `package-info.java`; nullable values are marked `@Nullable`.
  NullAway enforces it at compile time.
* Arguments are validated at the public API boundary and fail fast with `NullPointerException`
  (via `Objects.requireNonNull`) or `IllegalArgumentException`, with a message naming the argument and the offending value.
* I/O failures surface as `UncheckedIOException`. No custom exception hierarchy until a caller needs to catch something specific.
* No `Optional` in fields or parameters; `Optional` only as a return type.

## 4. Documentation

* Every public type and public member has Javadoc. The build fails on missing or malformed Javadoc (`-Xdoclint:all`).
* The first sentence says what it is or what it does, in the present tense, in one line.
* Javadoc documents the contract: units, ranges, thread-safety, nullness, complexity when it matters, and what happens on invalid input.
* Every package has a `package-info.java` that explains the concept it holds.
* Every module has a `README.md` with: purpose, dependency coordinates, a minimal working example, configuration reference.
* Architectural decisions are recorded in `docs/adr/NNNN-title.md`.

## 5. Dependencies

A dependency is accepted only if it is mature (stable release line, wide adoption, active maintenance)
and its license is compatible with Apache 2.0. Versions live in `gradle/libs.versions.toml` only.

* Library modules depend on APIs, never on implementations: `opentelemetry-api` (not the SDK), `slf4j-api` (not a binding).
* `ladr4j-core` depends only on Lucene, the OpenTelemetry API, SLF4J API and JSpecify.

## 6. Code style

* Formatting is automatic (Spotless with palantir-java-format) and checked in CI. Nobody formats by hand.
* Compilation runs with `-Xlint:all -Werror`, Error Prone and NullAway. A warning is a build failure.
* Imports are explicit; no wildcard imports.
* A method does one thing. A class has one reason to change.
* Boilerplate is removed with the language and the tools the community recommends: records, static factories,
  `var` when the type is obvious, switch expressions, pattern matching, text blocks, try-with-resources. No Lombok and
  no code generators: modern Java makes them unnecessary.
* Code is idiomatic modern Java, in the spirit of *Effective Java*: records for values, `sealed` types for closed
  hierarchies, `AutoCloseable` and try-with-resources for every resource, static factories over public constructors,
  immutability by default, standard library types (`List.of`, `Map.copyOf`, `Duration`, `Path`) over custom ones.
* Hot paths (scoring, graph traversal) use primitive arrays and loops, without streams, boxing or per-element allocation.
  Everything else favours clarity.

## 7. Tests

* Test classes are named after the class they test, with the `Test` suffix: `AdaptiveLadrRetrieverTest`.
* Test methods describe the behaviour: `returnsExactResultsWhenGraphCoversCorpus()`.
* JUnit Jupiter and AssertJ. No mocking of types we own; tests use real, small in-memory corpora.
* A test checks a contract a user relies on: a behavior, an invariant, a failure mode. No tests of accessors,
  `toString` or implementation details.
* A test must not break when the implementation improves: no exact floating-point scores, no ordering among near-ties,
  no timings, no full error messages (a stable keyword at most). Prefer properties: "a relevant passage scores higher
  than an irrelevant one", "with a complete graph, LADR returns the exact results".
* Fewer, robust tests are better than many fragile ones. `@ParameterizedTest` replaces copy-pasted variants.
* Microbenchmarks use JMH and live in `src/jmh` of the module they measure.

## 8. Language

Code, Javadoc and documentation are written in American English, as the JDK and Lucene are: `neighbor`, `normalize`, `behavior`.
