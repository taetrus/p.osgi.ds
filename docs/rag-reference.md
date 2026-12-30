# RAG Reference: Document Q&A Configuration

The `com.kk.pde.ds.rag` bundle adds retrieval-augmented generation (RAG) to the
chatbot. The bundle ingests local documents. The LLM retrieves relevant passages through a
tool (search-as-tool). The existing chat/tool loop decides when to call the tool. The
bundle has no always-on inject-then-answer pipeline.

For the design and the decisions, see [rag-design.md](rag-design.md).

## Components

```
DocumentSearchTool (IMcpTool "document_search")  ← the LLM's retrieval entry point
        │
DocumentIngestionService  — parse → chunk → embed → store, and search
   ├─ DocumentParser  (MultiFormatDocumentParser)
   │     └─ OcrEngine (TesseractCliOcrEngine → tesseract subprocess)
   ├─ TextChunker     (SlidingWindowChunker)
   ├─ EmbeddingClient (OpenAiEmbeddingClient → /v1/embeddings)
   └─ VectorStore  ← InMemoryVectorStore (brute-force cosine over float[])
IngestDocumentsTool (IMcpTool "ingest_documents")  ← ingest a folder on demand
```

Each collaborator is an OSGi service behind an interface in `com.kk.pde.ds.rag.api`.
You can replace each service, for example `VectorStore` with pgvector. The callers do
not change.

The bundle has 8 DS components. The `OSGI-INF/*.xml` descriptors declare them.

## Supported formats

| Format | Extraction method |
|--------|-------------------|
| `.pdf` | Apache PDFBox 2.0.x |
| `.docx`, `.pptx` | The parser reads the OOXML zip directly. No Apache POI. No extra dependencies. |
| `.html`, `.htm` | The parser removes the tags and decodes the entities. |
| `.txt`, `.md` | The parser reads the file as UTF-8. |
| `.png`, `.jpg`, `.jpeg`, `.tif`, `.tiff`, `.bmp`, `.gif` | OCR of the full image. If OCR is not available, the parser skips the file and logs a warning. |

## Configuration

Set each value as a JVM system property (`-D<property>=<value>`). Some values also
accept an environment variable. A system property has priority over the environment
variable.

The embeddings client sends its requests through the
[model endpoint module](llm-and-chatbot.md#requests-to-the-model-endpoint), as the chat does. Thus the
API key and the base URL are the same as for the chat, and they come from the same sources in the same
sequence: the saved setting of the chat window, the system property, the environment variable, the
default. Refer to [llm-and-chatbot.md](llm-and-chatbot.md#precedence).

- The client reads the saved settings again for each search and for each file of an ingest. Thus a
  setting that you save applies to the next search, and you do not have to start the product again. All
  requests of one file use the same endpoint.
- The embeddings and the chat cannot use two different base URLs. If you select a local server for the chat,
  this server must also have the embedding model. Set `openrouter.embeddings.model` to its name.
- The model of the chat (`openrouter.model`, `OPENROUTER_MODEL` and the saved model) does not change the
  embedding model.
- After a change of the base URL or of the embedding model, the store keeps the earlier vectors. Ingest the documents
  again. A search finds out only one case by itself: the new vectors have a different length. Refer to
  [Passages from a different embedding model](#passages-from-a-different-embedding-model).

Before 2026-12-29, the client did not use the saved settings and `OPENROUTER_BASE_URL`, and it always
needed a key.

| Property | Env var | Default | Purpose |
|----------|---------|---------|---------|
| `openrouter.api.key` | `OPENROUTER_API_KEY` | none | API key. Only OpenRouter needs a key. |
| `openrouter.base.url` | `OPENROUTER_BASE_URL` | `https://openrouter.ai/api/v1` | The client sends embeddings requests to `{base}/embeddings`. |
| `openrouter.embeddings.model` | `OPENROUTER_EMBEDDINGS_MODEL` | `intfloat/multilingual-e5-large` | Embedding model. |
| `rag.docs.dir` | none | none | Folder to ingest at startup. The ingestion includes subfolders. |
| `rag.embedding.query.prefix` | none | `query: ` | E5 query role prefix. Set it to an empty value for a model that is not E5. |
| `rag.embedding.passage.prefix` | none | `passage: ` | E5 passage role prefix. |
| `rag.chunk.target.tokens` | none | `400` | Chunk size. Keep it below the 512-token E5 window. |
| `rag.chunk.overlap.tokens` | none | `50` | Chunk overlap (approximately 12%). |
| `rag.chunk.chars.per.token` | none | `4` | Characters per token. The chunker uses this ratio to estimate token counts. |
| `rag.ocr.enabled` | `RAG_OCR_ENABLED` | `true` | Set to `false` to disable OCR. |
| `rag.ocr.binary` | none | `tesseract` | Name or path of the Tesseract binary. |
| `rag.ocr.lang` | none | `eng` | Tesseract `-l` value, for example `eng+tur`. |
| `rag.ocr.timeout.seconds` | none | `60` | Time limit for the subprocess, for each image. |
| `rag.ocr.dpi` | none | `300` | Resolution for the rasterization of scanned PDF pages. |
| `rag.ocr.min.chars.per.page` | none | `16` | If a PDF page has fewer text-layer characters than this value, the parser treats the page as a scan. |
| `rag.ocr.max.images.per.doc` | none | `200` | Maximum number of embedded images to OCR in one document. |
| `rag.max.file.mb` | none | `100` | Maximum file size. The ingestion refuses a larger file and reports it as failed. |

> **E5 note:** `multilingual-e5-large` is asymmetric and sensitive to prefixes. The client
> adds `query: ` to queries and `passage: ` to passages. The model also truncates text
> after 512 tokens, so the default chunk target is 400. To use `qwen3-embedding-8B`, set the
> model and set both prefixes to empty values.

## Documents and limits

- The ingestion identifies a document by its real absolute path. When you ingest the same
  file again, through its folder or through its own path, its new chunks replace the old
  chunks. The replacement is one step, so a search during the ingest finds the old or the
  new chunks, not zero.
- Two files with the same relative name in different folders, for example two `README.md`
  files, are two documents. The citation shows only the relative name, for example
  `README.md (chunk 1)`.
- The ingestion stores a file completely or not at all. If a file fails, the old chunks of that
  file stay in the store.
- The ingestion does not store a file with no text, for example an empty file or a scan with no OCR. It is not a
  failed file. The result counts it (`1 with no text`) and names it: `~ empty.txt -> no text, so it is not stored`.
- If the store has chunks of an earlier version of such a file, they go away. The result then says
  `~ empty.txt -> no text, so its 3 earlier chunk(s) are removed`.
- When the bundle stops, the `-Drag.docs.dir` ingest stops after the current file. The log then names the files
  that the ingest did not process, after `Stopped: the ingest was interrupted.`
- When the model endpoint fails, the ingest stops. Refer to
  [Failures of the model endpoint](#failures-of-the-model-endpoint).
- The parser has these limits against a hostile or broken file:

  | Limit | Value |
  |-------|-------|
  | File size | `rag.max.file.mb` (100 MB) |
  | Decompressed content of one `.docx` or `.pptx` entry | 64 MB |
  | Decompressed content of one `.docx` or `.pptx` file, all entries together | 256 MB |
  | Pixels of one rendered PDF page | 50 million |
  | Depth of nested PDF forms that the image search follows | 16. A form that contains itself is read one time. |

## OCR behavior

OCR is on by default when a `tesseract` binary is available on the host.

- If the text layer of a PDF page has fewer characters than
  `rag.ocr.min.chars.per.page`, the parser treats the page as a scan. PDFBox
  `PDFRenderer` renders the page at `rag.ocr.dpi`. Then the OCR engine reads the full
  page. If OCR finds no text, the parser keeps the short text layer (for example `Total: 42`).
- A rendered page has 50 million pixels at most. For a larger page, the parser uses a
  lower DPI than `rag.ocr.dpi` and writes an `INFO` log line.
- On a PDF page with a text layer, the parser keeps the text. Then it sends each
  embedded image to OCR and adds the result.
- The parser sends each `.docx` image in `word/media/` to OCR and adds the result.
- The parser does not send `.pptx` images to OCR yet.

`TesseractCliOcrEngine` runs `tesseract <img> stdout -l <lang>` as a subprocess. OCR is
the only step that starts an external process. If the binary is not available, or if
`rag.ocr.enabled=false`, ingestion continues with text only.

At activation, the engine writes one of these log lines:

| Condition | Level | Log text |
|-----------|-------|----------|
| The binary operates | `INFO` | `TesseractCliOcrEngine activated (binary=..., lang=...)` |
| The binary does not operate | `WARN` | `TesseractCliOcrEngine: 'tesseract' not runnable; OCR disabled ...` |
| `rag.ocr.enabled=false` | `INFO` | `TesseractCliOcrEngine disabled via rag.ocr.enabled=false` |

### Install Tesseract

Install Tesseract one time on the host.

- macOS: `brew install tesseract`
- Windows: `winget install UB-Mannheim.TesseractOCR` or `choco install tesseract`

On Windows, make sure that `tesseract.exe` is on the `PATH`. Alternatively, set
`-Drag.ocr.binary=C:\path\to\tesseract.exe`.

To read more than one language, set `-Drag.ocr.lang`, for example `eng+tur`. Tesseract
must have the data files for each language.

For server runs, set `-Djava.awt.headless=true`. PDFBox and ImageIO use AWT.

## Run the feature

1. Build the p2 repository and the product:
   ```bash
   ./mvnw clean verify
   ```
2. Set the API key. A local server does not need a key:
   ```bash
   export OPENROUTER_API_KEY=your_key
   ```
3. Start the product:
   ```bash
   ./distribution/scripts/run.sh \
       -Dopenrouter.base.url=https://your-proxy/v1 \
       -Dopenrouter.embeddings.model=intfloat/multilingual-e5-large \
       -Drag.docs.dir=/path/to/your/documents
   ```
   On Windows `cmd.exe`, use these commands:
   ```cmd
   set OPENROUTER_API_KEY=your_key
   distribution\scripts\run.bat -Drag.docs.dir=C:\path\to\your\documents
   ```
4. Make sure that the log shows each component activation and these lines:
   ```
   DocumentIngestionService - Auto-ingesting documents from /path/to/your/documents
   DocumentIngestionService - Auto-ingest complete: Ingested N file(s), 0 failed, M chunk(s) added.
   ```
   If the path does not exist or is not readable, if a file failed and no file was stored, or if the ingest stopped
   before the last file, the log shows a warning. The warning starts with `Auto-ingest did not complete:` and gives the full
   result with the names of the files.
5. In the chatbot, ask a question about your documents. The model calls
   `document_search`. The answer includes citations such as `report.pdf (chunk 3)`.
6. Make sure that the answer ends with a **References** footer that lists the source
   documents. For the footer, refer to
   [llm-and-chatbot.md](llm-and-chatbot.md#references-footer).

## MCP tools

The two tools register through `IMcpToolRegistry`. You can call them from the chatbot
or send JSON-RPC requests to the MCP server at `http://localhost:8080/mcp`.

| Tool | Argument | Required | Default | Description |
|------|----------|----------|---------|-------------|
| `ingest_documents` | `path` | yes | none | A file or a folder to ingest. |
| `document_search` | `query` | yes | none | The search text. |
| `document_search` | `top_k` | no | `5` | Number of passages to return. An integer above 20 gives 20, and an integer below 1 gives 5. `5` and `5.0` are integers. Each other value is a failure. |

To ingest a folder, use this request:

```bash
curl -s -X POST http://localhost:8080/mcp -H 'Content-Type: application/json' -d \
 '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"ingest_documents","arguments":{"path":"/path/to/docs"}}}'
```

To search the documents, use this request:

```bash
curl -s -X POST http://localhost:8080/mcp -H 'Content-Type: application/json' -d \
 '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"document_search","arguments":{"query":"your question","top_k":"5"}}}'
```

On Windows `cmd.exe`, use these requests:

```cmd
curl -s -X POST http://localhost:8080/mcp -H "Content-Type: application/json" -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"ingest_documents\",\"arguments\":{\"path\":\"C:\\\\path\\\\to\\\\docs\"}}}"
curl -s -X POST http://localhost:8080/mcp -H "Content-Type: application/json" -d "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"document_search\",\"arguments\":{\"query\":\"your question\",\"top_k\":\"5\"}}}"
```

The value of `top_k` can be a JSON number or a string. The MCP server changes each
argument to a string before it calls the tool.

An `ingest_documents` call fails (`isError: true`) in these cases:

- The `path` argument is missing.
- The path does not exist.
- The product cannot read the path. The text is then `Cannot read <path>: AccessDeniedException`.
- A file or folder failed, and no file was stored. Files with no text do not change this rule.

If the ingest stored some files, the call is not a failure. The text names each failed file and
the cause. A file or folder that the product cannot read counts as failed, and the ingest continues with the
other files:

```
Ingested 1 file(s), 1 failed, 1 chunk(s) added.
! locked -> AccessDeniedException
  + good.txt -> 1 chunk(s)
Knowledge base now holds 1 chunk(s).
```

If the path contains no supported document, the call is also not a failure.

A `document_search` call fails in these cases:

- The `query` argument is missing.
- The `top_k` argument is not an integer: `Error: 'top_k' must be an integer, not 'abc'`.
- The embedding request for the query failed. The text gives the cause, for example
  `Error: the document search failed: the model endpoint gave HTTP 401: ...`.
- The store has passages, but all of them are from a different embedding model. Refer to
  [Passages from a different embedding model](#passages-from-a-different-embedding-model).

An empty document store and a search with no hits are not failures. The tool result also has the
names of the source documents. The chat shows them in the
[References footer](llm-and-chatbot.md#references-footer).

For the general MCP test procedure, see [mcp-server-testing.md](mcp-server-testing.md).

## Failures of the model endpoint

The embeddings client reports each failed request with its cause. The model endpoint module gives
the text. For all texts and their causes, refer to
[llm-and-chatbot.md](llm-and-chatbot.md#requests-to-the-model-endpoint). The client adds one text of its own:
`the model endpoint gave no usable answer: ...`. It shows that the answer is correct JSON, but does not have
one vector for each input.

An ingest stops at the first of these failures, because the next file would fail in the same way.
The files that are already stored stay in the store. The result names the files that the ingest did
not process:

```
Ingested 1 file(s), 1 failed, 2 not processed, 1 chunk(s) added.
+ a.txt -> 1 chunk(s)
  ! b.txt -> the model endpoint gave HTTP 503: overloaded
  Stopped: the next file would fail in the same way. These files were not processed:
  - c.txt
  - d.txt
Knowledge base now holds 1 chunk(s).
```

HTTP 400 and HTTP 413 are different. The endpoint then refuses the text of one file, for example
because it is too long. Only that file fails, and the ingest continues with the next file. This rule uses
only the HTTP status. An answer with HTTP 200 and an `error` field stops the ingest.

> **Note:** The client cannot see why the endpoint gives HTTP 400. If the cause is not the text of
> the file, for example an unknown model, then each file fails and the ingest does not stop.

The client sends a maximum of 16 chunks in one request. After a failed request, it sends no more
requests for that file.

## Passages from a different embedding model

A search can compare the query only with vectors of the same length. After a change of the base URL or of
the embedding model, the stored vectors can have a different length:

| Stored passages | Result of `document_search` |
|-----------------|-----------------------------|
| None has the length of the query | A failure: `Error: the document search failed: the 12 stored passage(s) are from a different embedding model. Ingest the documents again` |
| Only some have the length of the query | The passages that fit. Then this text: `The search left out 3 stored passage(s), because they are from a different embedding model. Ingest their documents again.` |

An ingest of the same files replaces their passages. The passages of a file that does not exist now stay until the
product stops, because the store is only in memory.

If the two models give vectors of the same length, the search cannot see the difference. The scores then have no
meaning, and there is no warning.

## Network access

The embeddings client is the only RAG component that makes network calls. It calls the
configured embeddings endpoint.

The default `openrouter.base.url` is `https://openrouter.ai/api/v1`, a public internet
address. For an airgapped installation, set `openrouter.base.url` to an internal
endpoint. Make sure that the saved settings of the chat window do not have a different base URL, because a
saved setting has priority. Then the RAG components do not connect to the public internet.

Other bundles can also connect to the network. For example, the `http_fetch` MCP tool
in `com.kk.pde.ds.mcp.server` can send HTTP requests to URLs. For the known exposures, see
[SECURITY.md](../SECURITY.md).

`run.sh` and `run.bat` set `-Djavax.xml.accessExternalDTD=`,
`-Djavax.xml.accessExternalSchema=`, and `-Djavax.xml.accessExternalStylesheet=`. These
options prevent external DTD and schema access during XML parsing.

## Why not Apache Tika

Tika was the first plan. Each Tika release requires **slf4j 2.0**. slf4j 2.0 conflicts
with the slf4j 1.7 / Logback 1.2 stack of this project. It also breaks Felix Health
Check, which imports `org.slf4j.helpers [1.7,2.0)`.

A Tika upgrade would need a migration of the full runtime logging: Logback 1.3, Aries
SPI Fly, and Felix Health Check upgrades. We did not do that migration. The parser
extracts the text directly:

- PDFBox for PDF. PDFBox logs through commons-logging, not slf4j.
- A small OOXML zip reader for the Office formats.

The existing stack did not change.

## Why not firecrawl/pdf-inspector

We examined <https://github.com/firecrawl/pdf-inspector> (v0.2.6) on 2026-08-02. It is
not an OCR replacement. Its README says that it converts PDFs to Markdown "all without
OCR." It is the classifier that decides which pages need OCR. The Firecrawl OCR is the
proprietary GPU service behind their hosted `/parse`. That service is not part of the
open-source code. Thus pdf-inspector cannot replace `TesseractCliOcrEngine`.

It is also not useful for the job that it does. It has no JVM binding. It supports
only Rust, Python, Node, and WASM. Thus an integration must start its `detect-pdf` CLI
as a subprocess. That is the same subprocess pattern that we use now, but for a second
external binary. The project supplies no prebuilt binaries (`cargo install
pdf-inspector`). Thus the host would need a Rust toolchain. That is worse than
`brew install tesseract`.

Also, pdf-inspector would replace **PDFBox**, not Tesseract. But PDFBox must stay for
two reasons:

- PDFBox logs through commons-logging (see above).
- `PDFRenderer` does the page rasterization. pdf-inspector cannot do it.

One idea from pdf-inspector can be useful later. It classifies pages by samples of the
content streams. That method is more precise than our character-count rule
(`rag.ocr.min.chars.per.page`, see `extractPdfWithOcr` in
[`MultiFormatDocumentParser`](../com.kk.pde.ds.rag/src/com/kk/pde/ds/rag/internal/MultiFormatDocumentParser.java)). Our rule can classify a page as a scan when the
page has a small but real text layer, for example a chart with a short caption. Then
the parser rasterizes that page at 300 DPI without need. The result is extra work, not
incorrect output. Thus it is an idea for later, not a bug. Examine the repository again
if it adds a JVM binding.

## Verification record

The first verification occurred on 2026-06-12, with commit `f7dcbf3`. That commit added
the RAG bundle. The OCR engine came later, in commit `27e7bfa` on 2026-07-08.

- **Build:** `mvn clean verify` passed. This included the full Tycho reactor and the
  product assembly.
- **Runtime wiring:** we started the product. All the DS components activated (seven
  at that time). Both tools registered and appeared in the MCP `tools/list`. Logging
  (Logback 1.2.11) did not change.
- **Pipeline logic (offline):** the parser extracted `.txt`, `.html`, and `.docx`
  correctly. The chunker made overlapping chunks with citations. The cosine ranking in
  `InMemoryVectorStore` was correct.
- **End-to-end embed and retrieve:** we used a mock OpenAI-compatible
  `/v1/embeddings` server. Auto-ingest reported
  `Ingested 3 file(s), 0 failed, 3 chunk(s)`. `document_search` returned the passages
  with citations and scores.
- **Not verified:** the semantic ranking quality with the real
  `multilingual-e5-large` endpoint. That test needs the airgapped corporate proxy. The
  test used only a character-frequency mock, so it examined only the infrastructure.
- **2026-12-16 (`fix/rag-ingest`):** 28 tier-1 tests for the RAG bundle, with fakes for the
  embeddings and OCR. Product on Java 21 with the mock embeddings server:
  - Two folders with a `README.md` each: `Knowledge base now holds 2 chunk(s)`, and `document_search` found both.
  - A third ingest of one file through its own path kept 2 chunks.
  - `top_k` `50` returned the passages with no error.
  - A bundle stop during a `-Drag.docs.dir` ingest of 3000 files ended the ingest after 469 files.
  - Not tested on the product: the size and pixel limits, the OCR changes (no Tesseract run).
- **2026-12-29 (issue #87):** the failures of the model endpoint, on the macOS product with Java 21
  and a mock embeddings server:
  - `document_search` gave `isError: true` with the cause for HTTP 401, for a closed connection and
    for a refused connection.
  - `ingest_documents` stopped at HTTP 503 and named the files that it did not process. It
    continued after HTTP 413.
  - A `-Drag.docs.dir` ingest wrote `Auto-ingest did not complete` for HTTP 503 and for a missing key.
  - Not tested: a real model endpoint, and the product on Windows.
- **2026-12-29 (issue #91):** embeddings through the model endpoint module, on the macOS product and on the
  fat JAR, with Java 21 and a mock model endpoint:
  - With `OPENROUTER_BASE_URL` and no key, `ingest_documents` stored one file, and `document_search` found it.
    The requests had no `Authorization` header.
  - A key that was written to the settings file while the product ran was in the next search request.
  - With no key and the default address, the ingest failed with the text for the missing key.
  - Not tested: a real model endpoint, LM Studio, and Windows.
- **2026-12-30 (issue #82, corrections of the review):** the macOS product with Java 21, headless, and a mock model
  endpoint:
  - A folder with one empty file and one good file, and HTTP 503 from the endpoint: `ingest_documents` gave
    `isError: true`, with `0 file(s), 1 failed, 1 with no text`. With no fault, it stored the good file.
  - The mock then gave longer vectors. `document_search` gave `isError: true`, and named the passages from a
    different embedding model. After the ingest of a new file, it gave the new passage and the number that it left out.
  - A stored file that was empty at the next ingest had no passages in the store after it.
  - `top_k` `abc` gave `isError: true`.
  - Not tested on the product: an interrupted ingest, a real model endpoint, and Windows.
- **Not verified at runtime:** the current count of 8 DS components. That count comes
  from the `OSGI-INF/*.xml` descriptors in the source, not from a runtime check.
