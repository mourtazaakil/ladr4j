# ladr4j-mcp

A [Model Context Protocol](https://modelcontextprotocol.io) (MCP) server for `ladr4j`. It lets any MCP-capable agent
(Claude Desktop, Claude Code, IDEs) search a corpus with any `ladr4j` `Retriever` (BM25, dense, hybrid, LADR).

The server offers one tool, `search`, over standard input and output, which is how agents launch a local server.
If you only want to query a corpus from an agent, use the command-line tool: `ladr4j serve` runs this server
(see [`ladr4j-cli`](../ladr4j-cli)).

## Dependency

Gradle:

```kotlin
implementation("io.github.mourtazaakil:ladr4j-mcp:<version>")
```

Maven:

```xml
<dependency>
  <groupId>io.github.mourtazaakil</groupId>
  <artifactId>ladr4j-mcp</artifactId>
  <version>VERSION</version>
</dependency>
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

Standard input can be served once per process: the SDK reads it on a non-daemon thread that stays blocked in a read
after `close()`, and would swallow the input of a later server, so a second `serveStdio()` in the same JVM throws
`IllegalStateException`. End a program that serves standard input with `System.exit` after `close()`.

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

When the input closes, the server waits until the calls in flight are answered, for at most 30 seconds, then stops;
it stops at once when nothing is pending. A client that writes its requests and closes the pipe immediately still
receives the answers, unless they are still pending after 30 seconds: those are dropped.

## Using it from an agent

Build the command-line tool (`./gradlew :ladr4j-cli:installDist`), index a corpus (`ladr4j index`), then declare the
server.

Claude Desktop, in `claude_desktop_config.json`:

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

Claude Code:

```shell
claude mcp add ladr4j -- /path/to/ladr4j-cli/build/install/ladr4j/bin/ladr4j serve --corpus /path/to/corpus
```

The same `command` and `args` work in any client that launches stdio servers.

## Thread-safety

`Ladr4jMcpServer` is thread-safe. A server serves once: after `serveStdio()` returned or `close()` was called, create
another one (and standard input cannot be served again in the same process).
