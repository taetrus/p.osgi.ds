# MCP Server

This document describes the MCP (Model Context Protocol) server and client bundles. It
gives the protocol, the 9 tools, the limits, and the procedure to add a tool.

- [Overview](#overview)
- [Architecture](#architecture)
- [Protocol](#protocol)
- [Tool results](#tool-results)
- [Tools](#tools)
- [Request limits](#request-limits)
- [MCP client bundle](#mcp-client-bundle)
- [settings/mcp.json](#settingsmcpjson)
- [Try it](#try-it)
- [Add a custom tool](#add-a-custom-tool)
- [Related documents](#related-documents)

**Warning:** The HTTP surface has no authentication, and it listens on all network interfaces. Use it on a trusted network only. The tools
`http_fetch` and `ingest_documents` let a caller read URLs and local files. Read
[`../SECURITY.md`](../SECURITY.md) before you expose port 8080.

## Overview

The MCP bundles make a tool-call server that follows the
[Model Context Protocol](https://modelcontextprotocol.io/) specification. The server
speaks JSON-RPC 2.0 over HTTP at `http://localhost:8080/mcp`. Most MCP servers use Python
or Node. This server runs in Equinox, and each tool is an OSGi DS component.

| Bundle | Contents |
|--------|----------|
| `com.kk.pde.ds.mcp.api` | The contract: `IMcpTool`, `ToolResult`, `IMcpToolRegistry`, `ToolInfo` and `UnknownToolException`. Also the hand-written `Json` class. |
| `com.kk.pde.ds.mcp.server` | `McpServlet`, `McpToolRegistry`, and 7 tools. |
| `com.kk.pde.ds.rag` | 2 more tools: `document_search` and `ingest_documents`. |
| `com.kk.pde.ds.mcp.client` | `McpClient`, a demo client that calls the server at startup. |
| `com.kk.pde.ds.mcp.llm` | `OpenRouterAgent`. It gives the same tools to an LLM. Refer to [llm-and-chatbot.md](llm-and-chatbot.md). |

## Architecture

```
IMcpTool (service interface, com.kk.pde.ds.mcp.api)
    ├── echo, greet, system_info,          ─┐  com.kk.pde.ds.mcp.server/.../tools/
    │   calculator, date_time,              │
    │   bundle_list, http_fetch             ├── each tool is a @Component(service = IMcpTool.class)
    └── document_search, ingest_documents  ─┘  com.kk.pde.ds.rag/.../tool/
            │
    McpToolRegistry  (@Reference, cardinality 0..n, policy dynamic)
            │
            ├── McpServlet       (HTTP Whiteboard servlet at /mcp, JSON-RPC 2.0)
            └── OpenRouterAgent  (in-process tool calls for the LLM)
```

- `McpToolRegistry` collects all `IMcpTool` services. Its reference has the cardinality
  `0..n` and the policy `dynamic`. Thus a tool can start or stop at runtime, and the
  registry does not restart.
- `IMcpToolRegistry` has two operations. `listTools()` gives the name, the description and the
  input schema of each tool. `callTool(name, arguments)` calls a tool. No operation gives a
  tool object to a caller.
- The registry finds a tool by the value of `getName()`. If two tools have the same name,
  the registry calls the first tool that it received.
- The registry handles the exceptions of a tool and writes the log lines of each call (refer
  to [Tool results](#tool-results)).
- `McpServlet` registers through the OSGi HTTP Whiteboard with the pattern `/mcp`. Felix
  HTTP Jetty serves it on port 8080.
- `OpenRouterAgent` uses the same registry. It calls the tools in-process, not through
  HTTP.

## Protocol

The servlet accepts only HTTP POST with a JSON body. Other HTTP methods get the default
servlet error (HTTP 405). The server identifies itself as `osgi-mcp-server`, version
`1.0.0`.

| Method | Result |
|--------|--------|
| `initialize` | `protocolVersion` `2024-11-05`, `capabilities` `{"tools":{}}`, and `serverInfo`. |
| `ping` | An empty result `{}`. |
| A notification (a request with no `id`, for example `notifications/initialized` or `notifications/cancelled`) | HTTP 204 with no body. JSON-RPC 2.0 does not allow a response to a notification. |
| `tools/list` | `tools`: an array with `name`, `description` and `inputSchema` for each tool. |
| `tools/call` | `content`: one item `{"type":"text","text":"..."}`, and `isError`. |

The response keeps the JSON type of the request `id` (string, number or `null`). An integer `id` larger than a Java `long` stays exact.

The servlet reads the body as UTF-8 when the request does not name a charset. Thus `curl -d` without `Content-Type` also sends letters such as `ğüşıöç` correctly.

For `tools/call`, send `params.name` and `params.arguments`. The servlet changes each
argument value to a string before it calls the tool:

- A number becomes its text. `5` and `"5"` give the same value `"5"`.
- A nested object or array becomes its JSON text.

A failed tool call is a result with `isError: true`. An unknown tool is a JSON-RPC error,
because no tool ran. The
[MCP specification](https://modelcontextprotocol.io/specification/2025-11-25/server/tools#error-handling)
has the same rule.

### Error codes

| Code | Message | Cause |
|------|---------|-------|
| `-32700` | `Parse error: ...` | The body is not valid JSON, or it has more than 512 levels of nested arrays and objects. |
| `-32600` | `Invalid request: not a JSON object` | The body is valid JSON, but not an object (for example, a batch array). |
| `-32600` | `Invalid request: missing method` | The object has no `method`. |
| `-32600` | `Request too large` | The body is larger than 1 MB. The HTTP status is 413. |
| `-32600` | `Unknown charset in the Content-Type of the request` | The `Content-Type` has a charset that Java does not know, for example `charset=nope`. The HTTP status is 400. |
| `-32601` | `Method not found: <method>` | The method is not in the table above. |
| `-32602` | `Missing tool name in params` | `tools/call` has no `params.name`. |
| `-32602` | `Unknown tool: <name>` | No registered tool has that name. |

All other errors use HTTP status 200 with a JSON-RPC `error` object.

## Tool results

Each tool call gives a tool result (`ToolResult`). It has three parts:

| Part | Contents | MCP client | Chat loop |
|------|----------|------------|-----------|
| Text | The answer, or the cause of the failure | `content[0].text` | The model gets the text, also after a failure. Thus it can correct the arguments and try again. |
| Failure mark | `true` if the call failed | `isError` | Not used. The text must say that the call failed. |
| Sources | The names of the documents that the result used. Only `document_search` reports sources. | Not in the response. The text has the citations. | The [References footer](llm-and-chatbot.md#references-footer) |

These calls are failures:

- An argument is missing or invalid.
- `calculator` divides by zero.
- `http_fetch` gets no answer, for example because the connection is refused, or because the server does not
  use HTTP.
- `document_search` cannot embed the query, because the request to the model endpoint fails.
- `document_search` finds only passages from a [different embedding model](rag-reference.md#passages-from-a-different-embedding-model).
- `ingest_documents` gets a path that does not exist or that is not readable, or a file fails and no file is stored.
- The tool throws an exception. The text is then `Error: <message>`.
- The tool returns `null`.
- The tool is for a different version of the tool contract. The text names the tool and the version that it needs:
  `Error: the tool '<name>' does not fit this product. A tool needs version 2.0 of the package com.kk.pde.ds.mcp.api (...)`.

These calls are not failures:

- `document_search` finds nothing, or the document store is empty.
- `ingest_documents` stores some files, and other files or folders fail. The text names each of them
  and the cause. If the model endpoint stopped the ingest, the text also names the files that the
  tool did not process.
- `ingest_documents` finds no supported document in a path that exists, or only files with no text.
- `http_fetch` gets an HTTP status. This includes 404 and 500, and a response that ends before
  the body is complete.

The registry writes these log lines. It writes the arguments and the texts as JSON, so that each
call stays on one line:

| Level | Line |
|-------|------|
| `INFO` | `Tool call: <name> args=<arguments>` |
| `DEBUG` | `Tool result of <name>: <text>` |
| `WARN` | `Tool call failed: <name>: <text>`, or `Unknown tool: <name>` |
| `ERROR` | `Tool call failed: <name>` with the stack trace, when the tool threw an exception or is for a different version of the contract |

## Tools

The server has 9 tools when all bundles of the main product are active.

| Tool | Bundle | Arguments | Result and limits |
|------|--------|-----------|-------------------|
| `echo` | `mcp.server` | `message` (required) | `Echo: <message>`. |
| `greet` | `mcp.server` | `name` (optional) | Calls `IGreet.greet()`, which writes a log line. Returns `Hello, <name>!`, or `Hello from OSGi MCP!` without `name`. |
| `system_info` | `mcp.server` | none | Java version, OS name and version, CPU architecture, total heap and free heap in MB. |
| `calculator` | `mcp.server` | `a`, `b`, `operation` (all required) | `operation` is `add`, `subtract`, `multiply` or `divide`. A whole result shows no decimal point. Division by zero is a failure with the text `Error: division by zero`. |
| `date_time` | `mcp.server` | `format` (optional) | The current date and time. The default pattern is `yyyy-MM-dd HH:mm:ss z`. `format` is a `SimpleDateFormat` pattern. |
| `bundle_list` | `mcp.server` | `filter` (optional) | One line for each bundle: ID, symbolic name, version and state. `filter` is a substring of the symbolic name. Case is not important. |
| `http_fetch` | `mcp.server` | `url` (required) | Sends a GET request. The tool accepts only `http://` and `https://` URLs. The connect and read timeouts are 5 s each. The tool returns the status and a maximum of 4096 characters of the body. It does not follow a redirect: it returns the status and the `Location` header. |
| `document_search` | `rag` | `query` (required), `top_k` (optional) | The best passages with citation and score. `top_k` is an integer, 5 by default. A value above 20 gives 20, and a value below 1 gives 5. Each passage is a maximum of 800 characters. |
| `ingest_documents` | `rag` | `path` (required) | Ingests a file, or a folder and its subfolders. Returns the result of each file and the new chunk count. |

For the RAG tools, refer to [rag-reference.md](rag-reference.md). For a test procedure for
each tool, refer to [mcp-server-testing.md](mcp-server-testing.md).

## Request limits

- `/mcp` accepts a request body of 1 MB (1,048,576 characters) or less. A larger body
  gets HTTP 413 and the JSON-RPC error `-32600` `Request too large`.
- `http_fetch` returns a maximum of 4096 characters of the response body.
- `document_search` returns a maximum of 20 passages.

## MCP client bundle

`com.kk.pde.ds.mcp.client` contains `McpClient`, a DS component. It shows the client side
of the protocol from inside the framework.

1. At activation, `McpClient` reads the server URL from `-Dmcp.server.url`. The default
   is `http://localhost:8080/mcp`.
2. It starts the daemon thread `mcp-client`. The thread waits 3 seconds, so that the
   HTTP server can register the servlet.
3. The thread sends `initialize`, then `notifications/initialized`, then `tools/list`.
4. The thread calls only 3 tools: `echo`, `greet` (with `name` `OSGi`) and
   `system_info`.
5. It writes each response to the log. The last line is
   `=== MCP Client Protocol Run Complete ===`.

If the server does not answer `initialize`, the client logs
`Failed to connect to MCP server at <url>` and stops.

If the server answers with an HTTP error, the log line has the status and the response body:
`HTTP POST failed: HTTP 500 from <url>: <body>`. When the bundle stops, the thread stops at
its next step and logs `MCP Client stopped` (or `MCP Client interrupted` during the 3-second wait).

## settings/mcp.json

`settings/mcp.json` is a configuration file for an external MCP client, for example
Claude Code or an IDE. It tells that client where the server is:

```json
{
  "mcpServers": {
    "osgi-mcp": {
      "type": "http",
      "url": "http://localhost:8080/mcp"
    }
  }
}
```

No code in this project reads the file. `distribution/pom.xml` copies it into each
product:

- On Windows, it goes to `win32/win32/x86_64/settings/`.
- On macOS, it goes to `macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse/settings/`.

## Try it

1. Start the main product. Refer to [running.md](running.md).
2. List the tools.

   macOS:

   ```bash
   curl -s -X POST http://localhost:8080/mcp -H 'Content-Type: application/json' \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
   ```

   Windows `cmd.exe`:

   ```cmd
   curl -s -X POST http://localhost:8080/mcp -H "Content-Type: application/json" -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"
   ```

3. Call the tool `echo`.

   macOS:

   ```bash
   curl -s -X POST http://localhost:8080/mcp -H 'Content-Type: application/json' \
     -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"echo","arguments":{"message":"hi"}}}'
   ```

   Windows `cmd.exe`:

   ```cmd
   curl -s -X POST http://localhost:8080/mcp -H "Content-Type: application/json" -d "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"message\":\"hi\"}}}"
   ```

4. Make sure that the result contains `Echo: hi`.
5. Make sure that the OSGi console shows the `McpClient` lines approximately 3 seconds
   after startup.

## Add a custom tool

The build does not make DS descriptors from the annotations. Each bundle keeps a
hand-written XML file in `OSGI-INF/` for each component. The jar contains these files
without change. Thus a new tool needs a Java class **and** an XML file.

Use `EchoTool` in `com.kk.pde.ds.mcp.server` as the model.

1. Select the bundle for the tool. You can use an existing bundle or a new bundle.
2. Open `META-INF/MANIFEST.MF` of the bundle.
3. Make sure that `Import-Package` contains these packages:

   ```
   com.kk.pde.ds.mcp.api;version="[2.0,3)",
   org.osgi.service.component.annotations;version="1.5.1";resolution:=optional
   ```

   If the class writes log lines, also import `org.slf4j;version="1.7.32"`.

   Do not omit the version range. It is the only protection against a different version of the contract:

   - With the range, the framework refuses a bundle that does not fit. For example, a bundle with the range
     `[1.0,2)` is for the old contract, in which `execute` returned a `String`. The framework does not resolve
     such a bundle. The error message is `Unresolved requirement: Import-Package: com.kk.pde.ds.mcp.api`.
   - With no range, the framework starts each such bundle, and the tool is in the tool list. The fault shows only
     when a client calls the tool: each call fails with `Error: the tool '<name>' does not fit this product. ...`.

4. Make sure that the `Service-Component` header includes the new XML file. The value
   `OSGI-INF/*.xml` includes all files. Some bundles list each file by name.
5. Make sure that `bin.includes` in `build.properties` contains `OSGI-INF/`.
6. Write the class. Use a unique tool name. Write the input schema as a JSON Schema
   string:

   ```java
   package com.example.tools;

   import java.util.Map;

   import org.osgi.service.component.annotations.Component;

   import com.kk.pde.ds.mcp.api.IMcpTool;
   import com.kk.pde.ds.mcp.api.ToolResult;

   @Component(service = IMcpTool.class)
   public class UpperCaseTool implements IMcpTool {

       @Override
       public String getName() {
           return "upper_case";
       }

       @Override
       public String getDescription() {
           return "Returns the text in upper case";
       }

       @Override
       public String getInputSchema() {
           return "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\","
               + "\"description\":\"Text to change\"}},\"required\":[\"text\"]}";
       }

       @Override
       public ToolResult execute(Map<String, String> arguments) {
           String text = arguments.get("text");
           if (text == null || text.isEmpty()) {
               return ToolResult.failure("Error: text is required");
           }
           return ToolResult.ok(text.toUpperCase());
       }
   }
   ```

   - Use `ToolResult.failure(text)` for each call that cannot do its work. Do not return such a
     text with `ToolResult.ok(text)`. The model gets only the text, so start it with `Error:`
     and say what is incorrect.
   - You do not have to catch exceptions. The registry makes a failure from each exception.
   - If the tool answers from documents, use `ToolResult.ok(text, sources)`. The chat then
     shows the document names in its References footer.

7. Write the file `OSGI-INF/com.example.tools.UpperCaseTool.xml`:

   ```xml
   <?xml version="1.0" encoding="UTF-8"?>
   <scr:component xmlns:scr="http://www.osgi.org/xmlns/scr/v1.1.0" name="com.example.tools.UpperCaseTool">
      <service>
         <provide interface="com.kk.pde.ds.mcp.api.IMcpTool"/>
      </service>
      <implementation class="com.example.tools.UpperCaseTool"/>
   </scr:component>
   ```

8. If the class has a `@Reference`, add a `<reference>` element to the XML file. Use
   `com.kk.pde.ds.mcp.server.tools.GreetTool.xml` as the model.
9. If the bundle is new, add it to `com.kk.pde.ds.feature/feature.xml` and to
   `distribution/p2.product`. Also add the module to the parent `pom.xml`.
10. Build the project with `./mvnw clean verify`.
11. Start the product.
12. Send `tools/list` to `/mcp`. Make sure that the result contains `upper_case`.
13. Call `upper_case` with no arguments. Make sure that the result has `"isError":true`.

**Note:** `OpenRouterAgent` uses the same registry. Thus the LLM can also call the new
tool. No other change is necessary.

**Caution:** Validate each argument in `execute`. The LLM and each HTTP client can send
any value. Do not give a tool access to files or network addresses without a limit.
Refer to [`../SECURITY.md`](../SECURITY.md).

## Related documents

| Document | Contents |
|----------|----------|
| [mcp-server-testing.md](mcp-server-testing.md) | The manual JSON-RPC test procedure for each method and each tool. |
| [llm-and-chatbot.md](llm-and-chatbot.md) | The LLM agent loop and the Swing chatbot that use these tools. |
| [rag-reference.md](rag-reference.md) | The RAG bundle and its two tools. |
| [`../SECURITY.md`](../SECURITY.md) | The known exposures of `/mcp`, `http_fetch` and `ingest_documents`. |
