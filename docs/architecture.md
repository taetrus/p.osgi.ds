# Architecture

This document describes the 18 application bundles and their Declarative Services (DS) wiring.
Each diagram comes from the `OSGI-INF/*.xml` files, because Felix SCR reads those files.
The `.java` annotations do not control SCR in this project. See "How SCR reads the wiring".

## Three runtimes

The build makes five products. They make three separate runtimes:

| Runtime | Products | Bundles | Transport |
|---|---|---|---|
| Main product | `distribution/p2.product` | `api`, `imp`, `app`, `rest`, `webconsole.terminal`, `mcp.api`, `mcp.server`, `mcp.client`, `openrouter`, `mcp.llm`, `chatbot`, `rag` | HTTP on port 8080 (`org.osgi.service.http.port=8080` in `distribution/configuration/config.ini`) |
| ECF pair | `com.kk.pde.ds.ecf.host.product`, `com.kk.pde.ds.ecf.consumer.product` | `ecf.api`, `ecf.host`, `ecf.consumer` | ECF Generic provider on `ecftcp://localhost:3288/server`, static EDEF file |
| Spike pair | `com.kk.pde.ds.spike.master.product`, `com.kk.pde.ds.spike.detail.product` | `spike.api`, `spike.master`, `spike.detail` | ECF Generic provider on `ecftcp://localhost:3289/catalog`, static EDEF file |

Each ECF and spike product runs in its own JVM. These four products do not include Felix HTTP or the Felix WebConsole.

In the diagrams, a box is a DS component. A solid arrow `A --> B` means "component A has a `<reference>` to the service that B provides".
The arrow label is the service interface. A dotted arrow shows a link that is not a DS reference.

## Main product

### Greeting and REST

```mermaid
flowchart LR
  subgraph imp["com.kk.pde.ds.imp"]
    Greet["Greet<br/>provides IGreet"]
    HC["GreetHealthCheck<br/>provides HealthCheck"]
  end
  subgraph app["com.kk.pde.ds.app"]
    App["App<br/>activate=start, deactivate=stop"]
  end
  subgraph rest["com.kk.pde.ds.rest"]
    GS["GreetServlet<br/>provides Servlet /api/greet/*"]
  end
  subgraph srv["com.kk.pde.ds.mcp.server"]
    GT["GreetTool<br/>provides IMcpTool 'greet'"]
  end
  subgraph cb["com.kk.pde.ds.chatbot"]
    CS["ChatService<br/>provides ChatService"]
  end
  App -->|IGreet| Greet
  App -->|ChatService| CS
  HC -->|IGreet| Greet
  GS -->|IGreet| Greet
  GT -->|IGreet| Greet
```

- `IGreet` (in `com.kk.pde.ds.api`) has four consumers: `App`, `GreetHealthCheck`, `GreetServlet` and `GreetTool`.
- `App.start()` calls `greet()`. It then opens the Clock window and the `ChatFrame` window on the Swing event thread. `App.stop()` disposes the two windows.
- `GreetHealthCheck` provides `org.apache.felix.hc.api.HealthCheck`, with `hc.name=Greet Service Health Check` and `hc.tags=application,greet`. Its `execute()` method calls `greet()`.
- `GreetServlet` registers on the HTTP Whiteboard at `/api/greet/*`.

### MCP, LLM and chatbot

```mermaid
flowchart TB
  subgraph mcpapi["com.kk.pde.ds.mcp.api (contract)"]
    API["IMcpTool, ToolResult,<br/>IMcpToolRegistry, ToolInfo, Json"]
  end
  subgraph srv["com.kk.pde.ds.mcp.server"]
    REG["McpToolRegistry<br/>provides IMcpToolRegistry"]
    SERV["McpServlet<br/>provides Servlet /mcp"]
    T7["7 tools, each provides IMcpTool:<br/>echo, greet, calculator, system_info,<br/>date_time, bundle_list, http_fetch"]
  end
  subgraph rag["com.kk.pde.ds.rag"]
    T2["DocumentSearchTool, IngestDocumentsTool<br/>provide IMcpTool:<br/>document_search, ingest_documents"]
  end
  subgraph llm["com.kk.pde.ds.mcp.llm"]
    AG["OpenRouterAgent<br/>provides OpenRouterAgent"]
    CONV["Conversation, TurnResult<br/>(plain classes)"]
    LCS["LlmChatServlet<br/>provides Servlet /llm/chat"]
  end
  subgraph cb["com.kk.pde.ds.chatbot"]
    CS["ChatService<br/>provides ChatService"]
  end
  subgraph orl["com.kk.pde.ds.openrouter (plain classes)"]
    ME["ModelEndpoint, SavedSettings"]
  end
  subgraph cl["com.kk.pde.ds.mcp.client"]
    MC["McpClient<br/>no service, no reference"]
  end
  REG -->|"IMcpTool 0..n dynamic"| T7
  REG -->|"IMcpTool 0..n dynamic"| T2
  SERV -->|IMcpToolRegistry| REG
  AG -->|IMcpToolRegistry| REG
  LCS -->|OpenRouterAgent| AG
  CS -->|OpenRouterAgent| AG
  AG -.->|"makes"| CONV
  CS -.->|"Java call"| CONV
  AG -.->|"Java call"| ME
  T2 -.->|"Java call, through the RAG pipeline"| ME
  CS -.->|"Java call"| ME
  MC -.->|"HTTP POST localhost:8080/mcp"| SERV
```

- `mcp.api` exports one package, `com.kk.pde.ds.mcp.api`. It has version 2.0.0, and each importer has the range `[2.0,3)`. It holds the `IMcpTool` and `IMcpToolRegistry` interfaces, the values `ToolResult` and `ToolInfo`, `UnknownToolException`, and `Json`. `Json` is a JSON parser and serializer with no external dependencies. `mcp.server`, `openrouter`, `mcp.llm`, `chatbot` and `rag` use it.
- `McpToolRegistry` has one reference with cardinality `0..n` and policy `dynamic`. SCR calls `addTool()` and `removeTool()` when an `IMcpTool` service comes or goes. The registry collects 9 tools: 7 from `mcp.server` and 2 from `rag`. Its callers get descriptions of the tools and tool results, but no tool object.
- `GreetTool` is the only `mcp.server` tool with a reference. It needs `IGreet`, so `mcp.server` imports `com.kk.pde.ds.api`.
- `McpServlet` speaks JSON-RPC 2.0 at `/mcp`. It handles `initialize`, `notifications/initialized`, `tools/list` and `tools/call`.
- `OpenRouterAgent` makes conversations and runs the steps of each turn, with a maximum of 10 steps. A step is one request to the model endpoint. The agent calls each tool by name through the registry, in the same JVM. It does not use `/mcp`.
- `ModelEndpoint` (in `openrouter`) sends the chat requests of the agent, the model list requests of `chatbot` and the embedding requests of `rag`. They go to OpenRouter or a local server. It owns the settings, the HTTP exchange and the failures. It is a plain class and not a DS service: production and tests use the same class with different base URLs.
- `Conversation` (in `mcp.llm`) owns its messages and runs one turn at a time. It is a plain class and not a DS service. A turn gives a `TurnResult`: an answer with its sources, or a failure with its cause. After a failure, the conversation has the same messages as before the turn.
- `LlmChatServlet` (`/llm/chat`) calls `OpenRouterAgent.chat()`, which runs a new conversation of one turn for each request. It changes the cause of a failed turn into an HTTP status: 503 for a missing API key, 502 for all other causes. `ChatService` has the one conversation of the chat window and its settings. `ChatConfig` (a plain class in `chatbot`) holds the session model and the saved settings. The session model never goes into the settings file, so it does not change `/llm/chat`.
- `McpClient` has no DS reference, and its manifest imports no project package. It speaks only HTTP. It waits 3 seconds after activation, then sends these requests to `http://localhost:8080/mcp`:
  1. `initialize`
  2. `notifications/initialized`
  3. `tools/list`
  4. `tools/call` for `echo`
  5. `tools/call` for `greet`
  6. `tools/call` for `system_info`

### Document Q&A (RAG)

```mermaid
flowchart LR
  subgraph rag["com.kk.pde.ds.rag"]
    DST["DocumentSearchTool<br/>provides IMcpTool"]
    IDT["IngestDocumentsTool<br/>provides IMcpTool"]
    ING["DocumentIngestionServiceImpl<br/>provides DocumentIngestionService"]
    PAR["MultiFormatDocumentParser<br/>provides DocumentParser"]
    OCR["TesseractCliOcrEngine<br/>provides OcrEngine"]
    CH["SlidingWindowChunker<br/>provides TextChunker"]
    EMB["OpenAiEmbeddingClient<br/>provides EmbeddingClient"]
    VS["InMemoryVectorStore<br/>provides VectorStore"]
  end
  DST -->|DocumentIngestionService| ING
  IDT -->|DocumentIngestionService| ING
  ING -->|DocumentParser| PAR
  ING -->|TextChunker| CH
  ING -->|EmbeddingClient| EMB
  ING -->|VectorStore| VS
  PAR -->|OcrEngine| OCR
  EMB -.->|"Java call"| ME["openrouter ModelEndpoint"]
  REG["mcp.server McpToolRegistry"] -->|IMcpTool| DST
  REG -->|IMcpTool| IDT
```

- The `rag` bundle has 8 components. The service interfaces are in the exported package `com.kk.pde.ds.rag.api`.
- `DocumentIngestionServiceImpl` reads `-Drag.docs.dir` at activation. When the property has a value, the component ingests that folder.
- The two tools register as `IMcpTool`. Thus the registry, `/mcp` and the LLM agent get them with no change to another bundle.
- `OpenAiEmbeddingClient` knows the JSON of an embedding request, the embedding model and its prefixes. `ModelEndpoint` does the rest. The client makes a new `ModelEndpoint` for each search and for each file, so a saved setting applies without a restart.
- `TesseractCliOcrEngine` is the only component that starts an external process (`tesseract`).

## ECF pair

```mermaid
flowchart LR
  subgraph hostjvm["JVM 1: ecf.host product"]
    RGI["RemoteGreetImpl<br/>provides IRemoteGreet<br/>service.exported.interfaces=*<br/>service.exported.configs=ecf.generic.server"]
  end
  subgraph consjvm["JVM 2: ecf.consumer product"]
    EDEF["EDEF file<br/>OSGI-INF/remote-service/remote-greet-endpoint.xml"]
    PROXY["IRemoteGreet proxy<br/>(registered by ECF RSA)"]
    RGC["RemoteGreetConsumer<br/>1..1 dynamic"]
    GC["GreetCommand<br/>Gogo ecf:greet, 0..1 dynamic"]
  end
  RGI -.->|"ecftcp://localhost:3288/server"| PROXY
  EDEF -.->|"Remote-Service manifest header"| PROXY
  RGC -->|IRemoteGreet| PROXY
  GC -->|IRemoteGreet| PROXY
```

1. `RemoteGreetImpl` (`ecf.host`) registers `IRemoteGreet` with the `service.exported.*` properties. ECF Remote Service Admin (RSA) exports it on `ecftcp://localhost:3288/server`.
2. The `Remote-Service` header in the `ecf.consumer` manifest points to the EDEF file. ECF RSA reads the file, connects to the host and registers a proxy `IRemoteGreet`.
3. `RemoteGreetConsumer` and `GreetCommand` bind the proxy. `RemoteGreetConsumer` calls `greet("ECF")`. `GreetCommand` gives the Gogo command `ecf:greet`.

## Spike pair

```mermaid
flowchart LR
  subgraph mjvm["JVM 1: spike.master product (App-1)"]
    CSI["CatalogServiceImpl<br/>provides ICatalogService<br/>exported on ecftcp://localhost:3289/catalog"]
    MA["MasterApp<br/>1..1 static<br/>activate=start, deactivate=stop"]
  end
  subgraph djvm["JVM 2: spike.detail product (App-2)"]
    EDEF2["EDEF file<br/>OSGI-INF/remote-service/catalog-endpoint.xml"]
    PX["ICatalogService proxy"]
    DA["DetailApp<br/>0..1 dynamic<br/>activate=start, deactivate=stop"]
  end
  MA -->|"ICatalogService (local)"| CSI
  CSI -.->|ECF Generic provider| PX
  EDEF2 -.-> PX
  DA -->|"ICatalogService (remote)"| PX
```

- `spike.api` holds `ICatalogService` and the serializable value objects `CatalogItem`, `DockLayout`, `DockState`, `DockBounds` and `AnchorState`.
- `MasterApp` binds the local `CatalogServiceImpl`, not a proxy. `CatalogServiceImpl` keeps the catalog data and the selection.
- `DetailApp` binds the remote proxy. It polls `getDockState()` every 120 ms on a background thread.
- Results and run steps: [spike-isolation-results.md](spike-isolation-results.md).

## Bundle roles

| Bundle | Runtime | Components (from `OSGI-INF`) | Provides | References |
|---|---|---|---|---|
| `com.kk.pde.ds.api` | Main | none | exports `IGreet` | none |
| `com.kk.pde.ds.imp` | Main | `Greet`, `GreetHealthCheck` | `IGreet`, `HealthCheck` | `GreetHealthCheck` → `IGreet` |
| `com.kk.pde.ds.app` | Main | `App` | none | `IGreet`, `ChatService` |
| `com.kk.pde.ds.rest` | Main | `GreetServlet` | `Servlet` at `/api/greet/*` | `IGreet` |
| `com.kk.pde.ds.webconsole.terminal` | Main | `TerminalPlugin` | `Servlet` (WebConsole plugin, label `terminal`) | Gogo `CommandProcessor` (optional, 0..1, dynamic) |
| `com.kk.pde.ds.mcp.api` | Main | none | exports `IMcpTool`, `ToolResult`, `IMcpToolRegistry`, `ToolInfo`, `UnknownToolException`, `Json` | none |
| `com.kk.pde.ds.mcp.server` | Main | `McpToolRegistry`, `McpServlet`, 7 tools | `IMcpToolRegistry`, `Servlet` at `/mcp`, 7 × `IMcpTool` | `IMcpTool` (0..n dynamic), `IMcpToolRegistry`, `IGreet` (`GreetTool`) |
| `com.kk.pde.ds.mcp.client` | Main | `McpClient` | none | none (HTTP only) |
| `com.kk.pde.ds.openrouter` | Main | none | exports `ModelEndpoint`, `ModelEndpointException`, `SavedSettings` | none |
| `com.kk.pde.ds.mcp.llm` | Main | `OpenRouterAgent`, `LlmChatServlet` | `OpenRouterAgent`, `Servlet` at `/llm/chat`, exports `Conversation`, `TurnResult` | `IMcpToolRegistry`, `OpenRouterAgent` |
| `com.kk.pde.ds.chatbot` | Main | `ChatService` | `ChatService` | `OpenRouterAgent` |
| `com.kk.pde.ds.rag` | Main | 8 components (see the RAG diagram) | 6 pipeline services, 2 × `IMcpTool` | internal services only |
| `com.kk.pde.ds.ecf.api` | ECF pair | none | exports `IRemoteGreet` | none |
| `com.kk.pde.ds.ecf.host` | ECF pair | `RemoteGreetImpl` | `IRemoteGreet` (exported) | none |
| `com.kk.pde.ds.ecf.consumer` | ECF pair | `RemoteGreetConsumer`, `GreetCommand` | `GreetCommand` (Gogo `ecf:greet`) | `IRemoteGreet` |
| `com.kk.pde.ds.spike.api` | Spike pair | none | exports `ICatalogService` and value objects | none |
| `com.kk.pde.ds.spike.master` | Spike pair | `CatalogServiceImpl`, `MasterApp` | `ICatalogService` (exported) | `ICatalogService` (local) |
| `com.kk.pde.ds.spike.detail` | Spike pair | `DetailApp` | none | `ICatalogService` (remote proxy) |

`com.kk.pde.ds.feature`, `distribution` and `com.kk.pde.ds.target` are packaging modules. They contain no components.

## How SCR reads the wiring

Felix SCR reads the component XML files that the `Service-Component` manifest header lists. In this project, people write these XML files by hand. The build does not make them from the `@Component`, `@Reference`, `@Activate` and `@Deactivate` annotations. Thus the XML file is the source of truth, and the annotations are documentation only.

The XML file must name each lifecycle method that does not use the default name:

- SCR calls a method named `activate` when the XML has no `activate` attribute.
- SCR calls a method named `deactivate` when the XML has no `deactivate` attribute.
- Each other method name must be in the XML, for example `activate="start"`.

Example: `App.stop()` has `@Deactivate`, but `App.xml` had no `deactivate` attribute. SCR looked for `deactivate()` and did not call `stop()`. When the bundle stopped, the Clock and Chat windows stayed open. Commit `7470d2c` added `deactivate="stop"` to `App.xml`.

When you add or change a component, do these steps:

1. Change the Java class.
2. Change the XML file in `OSGI-INF/` to match the class. Include the service, each reference and each lifecycle method name.
3. Make sure that the `Service-Component` header in `META-INF/MANIFEST.MF` includes the XML file.

## Design notes

- **Contract and runtime are separate.** `mcp.api` holds the contracts and the `Json` helper. `McpToolRegistry` collects tools through a `0..n` dynamic reference. A new bundle that registers an `IMcpTool` service appears in `tools/list` with no change to `mcp.server`.
- **The LLM agent does not use HTTP to call tools.** `OpenRouterAgent` references `IMcpToolRegistry` and calls each tool through it in the same JVM. The `/mcp` servlet is for external MCP clients.
- **Two entry points use one agent.** `LlmChatServlet` runs a conversation of one turn for each request. `ChatService` has one conversation with many turns. Both get their conversations from the one `OpenRouterAgent` component. The rules for the messages are thus only in `Conversation`, and the chat bundle knows no message format.
- **Three paths use one registry.** `McpServlet`, `LlmChatServlet` and `ChatService` all reach `IMcpTool.execute()` through `McpToolRegistry.callTool()`. Thus the lookup, the exception handling and the log lines of a tool call are in one place. A new tool service is available on all three paths at the same time.
- **The rules of the model endpoint have one home.** `ModelEndpoint` finds the API key, the model and the base URL. It gives each failure a reason. The chat window, its model list, `/llm/chat` and the embeddings thus use the same sequence of sources.
- **`mcp.client` has no compile-time link to the server.** It imports no `mcp.api` or `mcp.server` package. Thus it tests the public protocol over HTTP, as an external MCP client does.
