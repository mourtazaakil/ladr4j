# ladr4j-mcp

A [Model Context Protocol](https://modelcontextprotocol.io) (MCP) server for `ladr4j`. It lets any MCP-capable agent
(Claude Desktop, Claude Code, IDEs) search a corpus with any `ladr4j` `Retriever` (BM25, dense, hybrid, LADR).

The server offers one tool, `search`, over standard input and output, which is how agents launch a local server.
If you only want to query a corpus from an agent, use the command-line tool: `ladr4j serve` runs this server
(see [`ladr4j-cli`](../../tools/cli)).

## Dependency

```kotlin
implementation("io.github.mourtazaakil:ladr4j-mcp:<version>")
```

Requires Java 21 and the [MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk) 2.2 (`io.modelcontextprotocol.sdk:mcp`,
with its Jackson 3 JSON support), which comes with the dependency. No SDK type appears in the API. The jar has no
`module-info` because the SDK jars are automatic modules; its automatic module name is
`io.github.mourtazaakil.ladr4j.mcp`.

## Example

```java
try (OnnxEncoder encoder = OnnxEncoder.open(Model.MULTILINGUAL_E5_SMALL);
        Corpus corpus = Corpus.open(Path.of("data/corpus"), Corpus.Config.of(encoder));
        Ladr4jMcpServer server = Ladr4jMcpServer.of(AdaptiveLadrRetriever.of(corpus))) {

    server.serveStdio(); // blocks until the agent closes standard input
}
```

The corpus and the retriever stay owned by you: close them after the server. `close()` stops a running
`serveStdio()` from another thread.

Standard input can be served once per process: a second `serveStdio()` in the same JVM throws `IllegalStateException`.

## The `search` tool

| Argument | Type | Meaning |
|---|---|---|
| `query` | string, required | What to look for, in natural language. Must not be blank. |
| `limit` | integer, optional | Maximum number of passages, from 1 to `Config.maxLimit()`. Default: `Config.defaultLimit()`. |

The result carries the same passages twice, most relevant first, so that every client finds what it reads:

* `structuredContent`: `{"hits": [{"id": "...", "score": 0.83, "text": "...", "metadata": {"key": "value"}}]}`.
  MCP requires structured content to be a JSON object, hence the `hits` wrapper around the array.
* `content`: one text block that renders the same hits for humans and for clients that ignore structured content.

A blank query or a `limit` out of range is reported as a tool error (`isError: true`) that the agent can read and
correct; the server keeps serving.

## Configuration

`Ladr4jMcpServer.of(retriever, config)` takes a `Ladr4jMcpServer.Config`:

| Parameter | Default | Meaning |
|---|---|---|
| `name` | `ladr4j` | Server name announced to clients. |
| `version` | the library version (`dev` if unpackaged) | Server version announced to clients. |
| `defaultLimit` | 5 | Passages returned when the agent gives no `limit`. |
| `maxLimit` | 50 | Largest `limit` an agent may ask for. |

`Config.defaults()` returns the defaults and `withName`, `withVersion`, `withDefaultLimit` and `withMaxLimit` return
modified copies.

## Standard output

Standard output is the protocol channel: a stray line would corrupt it. While `serveStdio()` runs, later uses of
the process-wide `System.out` are redirected to standard error, and the library itself logs through SLF4J only.
Code that captured standard output earlier (a console log appender configured for standard output,
`FileDescriptor.out`, native code) still writes to the channel: configure your loggers to write to standard error
(SLF4J Simple does by default).

## Using it from an agent

Build the command-line tool (`./gradlew :ladr4j-cli:installDist`), index a corpus, then declare `ladr4j serve --corpus <path>` as a stdio server in the agent; the configuration examples are in [`ladr4j-cli`](../../tools/cli/README.md#ladr4j-serve).

## Limits

`Ladr4jMcpServer` is thread-safe and serves once: after `serveStdio()` returned or `close()` was called, create another one.
