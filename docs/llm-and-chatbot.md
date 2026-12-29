# LLM Integration and Chatbot UI

This document describes the model endpoint module (`com.kk.pde.ds.openrouter`), the LLM
bridge (`com.kk.pde.ds.mcp.llm`) and the Swing chatbot (`com.kk.pde.ds.chatbot`). It gives
the configuration, the turns and the steps, the `/llm/chat` endpoint and the user interface.

- [Overview](#overview)
- [Service wiring](#service-wiring)
- [Run the chatbot](#run-the-chatbot)
- [Configuration](#configuration)
- [Session model and saved model](#session-model-and-saved-model)
- [The default model](#the-default-model)
- [Requests to the model endpoint](#requests-to-the-model-endpoint)
- [Turns and steps](#turns-and-steps)
- [References footer](#references-footer)
- [HTTP endpoint /llm/chat](#http-endpoint-llmchat)
- [Chatbot window](#chatbot-window)
- [Settings dialog](#settings-dialog)
- [Markdown in answers](#markdown-in-answers)
- [Conversation](#conversation)
- [Logging and privacy](#logging-and-privacy)
- [Troubleshooting](#troubleshooting)
- [Related documents](#related-documents)

## Overview

The LLM bridge connects the MCP tool registry to a model endpoint. A model endpoint is a server
with an OpenAI-compatible HTTP interface, for example OpenRouter or LM Studio. The model can call the registered MCP
tools during a turn of a conversation. The tools run in the same JVM. The bridge does not call
the `/mcp` servlet.

| Bundle | Class | Role |
|--------|-------|------|
| `com.kk.pde.ds.openrouter` | `ModelEndpoint` | Plain class, not a DS service. It owns the settings, the HTTP exchange and the failures. |
| `com.kk.pde.ds.openrouter` | `SavedSettings` | Reads and writes `settings/chatbot.properties`. |
| `com.kk.pde.ds.mcp.llm` | `OpenRouterAgent` | DS service. It makes conversations. It runs the steps of a turn and calls the tools through `IMcpToolRegistry`. |
| `com.kk.pde.ds.mcp.llm` | `Conversation` | Plain class. It owns the messages of one conversation and runs one turn at a time. |
| `com.kk.pde.ds.mcp.llm` | `TurnResult` | What a turn gives back: an answer with its sources, or a failure with its cause. |
| `com.kk.pde.ds.mcp.llm` | `LlmChatServlet` | HTTP Whiteboard servlet at `/llm/chat`. It gives a conversation of one turn to HTTP clients. |
| `com.kk.pde.ds.chatbot` | `ChatService` | DS service. It has the conversation of the window and the settings. |
| `com.kk.pde.ds.chatbot` | `ChatConfig` | Holds the session model and the saved settings of the window. It applies and stores an edit in one operation. |
| `com.kk.pde.ds.chatbot` | `ModelSelector` | The list of models in the window. It shows the model that the next turn uses. |
| `com.kk.pde.ds.chatbot` | `ModelFetcher` | Gets the list of models that support tools through `ModelEndpoint`, or the cause of a failure. |
| `com.kk.pde.ds.chatbot` | `ChatFrame`, `ChatPanel`, `InputPanel`, `SettingsDialog` | The Swing window and its parts. |
| `com.kk.pde.ds.chatbot` | `MarkdownStyler`, `DarkTheme` | Markdown text and colors. |

For the tools, refer to [mcp-server.md](mcp-server.md).

## Service wiring

```
IMcpToolRegistry
        │  @Reference
OpenRouterAgent ─────────────┐
        │  @Reference        │  @Reference
ChatService              LlmChatServlet (/llm/chat)
        │  @Reference
App (com.kk.pde.ds.app) → creates ChatFrame on the EDT
```

1. `OpenRouterAgent` gets `IMcpToolRegistry` through `@Reference`.
2. `ChatService` gets `OpenRouterAgent` through `@Reference`.
3. `App` gets `ChatService` through `@Reference`.
4. `App.start()` applies `DarkTheme`, then opens the clock window and `ChatFrame` on the
   event dispatch thread (EDT).
5. `App.stop()` closes the two windows when the component stops.

`ChatService` and `LlmChatServlet` use the same `OpenRouterAgent` instance. The chatbot gives
its `ModelEndpoint` as an argument to each turn. For `/llm/chat`, the agent makes a new
`ModelEndpoint` from the settings file for each request.

## Run the chatbot

1. Get an API key from OpenRouter.
2. Set the key and start the product.

   macOS:

   ```bash
   export OPENROUTER_API_KEY=your_key_here
   ./distribution/scripts/run.sh
   ```

   Windows `cmd.exe`:

   ```cmd
   set OPENROUTER_API_KEY=your_key_here
   distribution\scripts\run.bat
   ```

   Windows PowerShell:

   ```powershell
   $env:OPENROUTER_API_KEY = "your_key_here"
   distribution\scripts\run.bat
   ```

3. Wait for the window "OSGi Chatbot". It shows `Connected! Loaded N tool-capable models.`
4. Select a model in the list, or keep the default model.
5. Ask a question that needs a tool, for example *"what bundles are running?"*.
6. Make sure that the answer contains the bundle list. The model calls `bundle_list`.

You can also give the key as a system property:
`./distribution/scripts/run.sh -Dopenrouter.api.key=your_key`. The scripts put all
`-D` flags before `-jar`, so the JVM receives them.

To use a local LM Studio server, add `-Dopenrouter.base.url=http://localhost:1234/v1`.
Port 1234 is the LM Studio default. Start the LM Studio server first, for example with
`lms server start`. Checked against LM Studio 0.4.21 and
https://lmstudio.ai/docs/developer/openai-compat.

A local server does not need an API key. With no key, the request has no `Authorization`
header. If the authentication of LM Studio is on, give its key in the same way as the key of OpenRouter.
A chat with no key was tested on 2026-12-29 with a small local test server, not with LM Studio.

**Caution:** If a key is set, each request sends it to the base URL that is set, also when this is not OpenRouter. Thus a local
server gets your OpenRouter key when `OPENROUTER_API_KEY` is set. Set only a base URL that you trust.

## Configuration

### Keys and defaults

| File key (`settings/chatbot.properties`) | System property | Environment variable | Default |
|------------------------------------------|-----------------|----------------------|---------|
| `api.key` | `openrouter.api.key` | `OPENROUTER_API_KEY` | none. Only OpenRouter needs a key. |
| `model` | `openrouter.model` | `OPENROUTER_MODEL` | see [The default model](#the-default-model) |
| `base.url` | `openrouter.base.url` | `OPENROUTER_BASE_URL` | `https://openrouter.ai/api/v1` |

The agent sends chat requests to `{base.url}/chat/completions`. `ModelFetcher` gets the [model list](#model-list)
from `{base.url}/models`. Both use `ModelEndpoint`. The code accepts a trailing `/` on the base URL.

The API key and the base URL also apply to the embedding requests of the document search. The client sends them
to `{base.url}/embeddings`. The model does not apply to them: the embedding model has its own setting. Refer to
[rag-reference.md](rag-reference.md#configuration).

### Precedence

For each setting, the chat window and `/llm/chat` use the first non-empty value in this sequence:

1. The saved setting in `settings/chatbot.properties`
2. The system property (`-D`)
3. The environment variable
4. The default

The `model` field of a `/llm/chat` request has precedence over all of them. In the chat window, the
[session model](#session-model-and-saved-model) has precedence over all of them.

`/llm/chat` reads the file for each request. Thus a setting that you save in the chat window
applies to the next request, and you do not have to start the product again. A session model does
not change `/llm/chat`.

Before 2026-12-29, `/llm/chat` did not read the file. The environment variables for the model and
the base URL had an effect only in the fat JAR.

A value that contains only spaces is an empty value. The code ignores the spaces and the line
breaks at the start and the end of a value.

### The settings file

The code reads `settings/chatbot.properties` relative to the working directory. The
run scripts change the working directory to the product directory before they start
Java:

| Platform | File location |
|----------|---------------|
| macOS | `<product>/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse/settings/chatbot.properties` |
| Windows | `<product>\win32\win32\x86_64\settings\chatbot.properties` |

`<product>` is `distribution/target/products/com.kk.pde.ds.product`.

If the file does not exist, `ChatConfig` makes it with three empty keys. An empty value
does not hide the `-D` property, the environment variable or the default. Only a value that
you write has precedence. A save keeps the other lines of the file, but not the comments.

The chat window reads the file when the product starts, and each time you open the **Settings** dialog. Thus it
also finds a value that you wrote into the file by hand.

If a line of the file is not correct, for example a Windows path with one `\`, the file is not readable:

- `/llm/chat`, the document search and the start of the chat window use the other sources. The log shows a warning.
- The chat window keeps the settings in use when you open the **Settings** dialog. The dialog shows them, and in red the
  text `The earlier settings stay in use: Cannot read the settings file ...`.
- A save fails and does not change the file, because it cannot keep the other lines.

A save makes a new file next to the old one (`chatbot.properties.tmp`), and then replaces the old one in one step. Thus a
failed save leaves the old file as it was. The new file has the permissions of the old one. On macOS, a file that did not exist
before is readable for its owner only. On Windows, it gets the permissions of its folder (not tested). The code does not
replace a read-only file. If the file is a symbolic link, the link stays. Not tested: a file system that cannot replace a
file in one step.

**Caution:** A value in the file has precedence over `-D` on each later start. To use
`-D` again, delete the value from the file.

## Session model and saved model

The chat window has two different values for the model:

| Value | How you set it | Where it is | When it ends |
|-------|----------------|-------------|--------------|
| **Session model** | Select a model in the list. | In memory only. It never goes into the file. | When you save, or when the window closes. |
| **Saved model** | Click **Set Default**, or click **Save** in the **Settings** dialog. | `settings/chatbot.properties` | When you save a different model, or an empty field. |

- The next turn uses the session model, if there is one. If there is none, the [precedence](#precedence) applies.
- A save applies immediately. The saved model replaces the session model, and the list shows it.
- Each **Save** in the dialog ends the session model, also if you changed only the API key or the base URL.
- An empty **Model** field in the dialog deletes the saved model and the session model. Then `-D`, the environment
  variable or the default applies.
- A turn that runs during a save continues with the earlier settings. The next turn uses the new settings.

If the write to the file fails, nothing changes: the session model and the earlier saved settings stay in use. The
window shows the cause: `Not saved, and the earlier settings stay in use: <cause>`. After a failed **Save**, the dialog
stays open with your values. Not tested: a disk with no free space.

A save writes the file before the window continues. The window does not start a second save during that time.

Before 2026-12-30, the two values were one. Thus a **Save** in the dialog wrote the model that you selected in the list. A
failed write was only in the log.

`ChatConfigTest` and `ModelSelectorTest` in `com.kk.pde.ds.chatbot/src_test/` check these rules without a window.

## The default model

The default model is `z-ai/glm-5.3:free`. In the code, only the constant `DEFAULT_MODEL` of
`ModelEndpoint` has this name. The other documents refer to this section. On 2026-12-16 the model completed the full tool loop
through `/llm/chat`: it called `calculator` and `greet` and returned both results.

The earlier defaults are not available on OpenRouter now:

- `minimax/minimax-m3.1-flash:free`. OpenRouter retired it on 2026-10-22.
- `google/gemini-flash-1.5`.

These free models completed the full tool loop through `/llm/chat` in an earlier test.
Not tested again on 2026-12-16:

- `nvidia/nemotron-3.5-lightning:free`
- `nvidia/nemotron-3-ultra-550b-a55b:free`

`poolside/laguna-s-2.1:free` returned a provider error in the same test.

Free models can disappear from OpenRouter. They also share a pool, so OpenRouter can
refuse a request with `Provider returned error (... temporarily rate-limited upstream ...)`.
On 2026-12-16 this error came three times in a row. One minute later the same model answered.
If the default model stops, use one of these methods to change the model:

- Start with `-Dopenrouter.model=<model-id>`, or set `OPENROUTER_MODEL`. This changes the chatbot
  and `/llm/chat`, but a saved model has precedence.
- In the chatbot, select a model in the list. Click **Set Default** to keep it.
- In the chatbot, enter the model in the **Settings** dialog and click **Save**.
- For one `/llm/chat` request, send the field `model`.

## Requests to the model endpoint

`ModelEndpoint` sends the requests of the chat, the model list and the document search. It is a plain class. An object of it has the settings of
the moment when a caller made it, and it does not change.

| Member | Purpose |
|--------|---------|
| `new ModelEndpoint(SavedSettings)` | Finds each setting (see [Precedence](#precedence)). |
| `post(path, title, json)` | Sends one request. Gives the JSON of the answer, or throws `ModelEndpointException`. |
| `getModelList()` | Gets the JSON of `/models`. For OpenRouter, it examines the API key first (see [Model list](#model-list)). |
| `getModel()`, `getBaseUrl()`, `getApiKeySource()` | The settings in use. No method gives the API key. |

A `POST` has the headers `HTTP-Referer: http://localhost:8080` and `X-Title`. The title of the
chat is `OSGi MCP Bridge`, and the title of the document search is `OSGi RAG`. The connect timeout is 10 s. The read timeout is 60 s for a `POST` and
30 s for a `GET`.

A failure has a reason, an HTTP status and a text. The log shows each failure at `WARN`:

| Condition | Reason | Text |
|-----------|--------|------|
| There is no API key, and the base URL is the default address of OpenRouter. No request goes out. | `NO_KEY` | `no API key. Set OPENROUTER_API_KEY or -Dopenrouter.api.key, or save a key in the Settings dialog` |
| No complete HTTP answer came: no connection, a timeout, or an address that is not correct. | `NO_CONNECTION` | `no answer from the model endpoint (<Java exception>)` |
| The server gave an answer that is not HTTP. | `NO_CONNECTION` | `no answer from the model endpoint (the server does not use HTTP)` |
| Java refuses the API key or the address, for example a key with a line break. | `NO_CONNECTION` | `the request is not possible. Examine the API key and the base URL` |
| The endpoint gave an error status. | `HTTP_STATUS` | `the model endpoint gave HTTP <status>: <text>` |
| The answer has no body. | `HTTP_STATUS` | `the model endpoint gave HTTP <status> with no text` |
| The status is 2xx, but the JSON has an `error` field. | `HTTP_STATUS` | `the model endpoint gave HTTP 200 with an error: <text>` |
| The status is 2xx, but the body is not JSON, or it is not complete. | `HTTP_STATUS` | `the model endpoint gave HTTP 200 with no JSON: <text>` |

For an error in the usual JSON format, `<text>` is `error.message`. The text of the provider
(`error.metadata.raw`) follows it in parentheses. For all other errors, `<text>` is the body. The text
is on one line, and the code cuts it after 1000 characters.

The text of a failure and the log lines do not contain the API key. If the endpoint repeats the key in its
text, the code shows `***` instead. For a key with less than 8 characters, the code does not do this.

If the server closes the connection with no answer, Java sends the `POST` a second time. This is the
default of `HttpURLConnection`.

## Turns and steps

A **turn** is one user message and all that follows it, until its answer or its failure. A **step** is
one request to `{base}/chat/completions` in a turn. A turn has one step or more, because the model can
call tools before it answers. `Conversation.send()` runs a turn, and `OpenRouterAgent` runs its steps.

1. The agent gets a `ModelEndpoint`. All steps of the turn use it.
2. The agent makes the tool list from the registry. Each tool becomes
   `{"type":"function","function":{"name","description","parameters"}}`. The input
   schema of the tool is the value of `parameters`.
3. The agent sends `model`, `messages`, `tools` and `"tool_choice":"auto"`.
4. The agent reads `choices[0].message.tool_calls` and `choices[0].finish_reason`:
   - The message has tool calls: the agent continues with item 5, whatever the
     `finish_reason`. Some providers send tool calls with `finish_reason` `stop`.
   - `stop`, or no value: the turn gives the text as the answer, with the
     [References footer](#references-footer).
   - Another value, for example `length` (no tokens left) or `content_filter`: the agent
     logs a warning. The text that came is the answer, with the note
     `(The model stopped early: finish_reason=length)`.
   - There is no text: the turn fails, whatever the `finish_reason`.
5. The agent adds one assistant message that contains **all** the tool calls of the
   step. Strict providers reject messages that echo only the first call.
6. For each tool call, the agent does these steps:
   1. It reads the arguments. A model can send them as a JSON string or as a JSON
      object. The agent accepts the two forms. An empty text and `null` mean "no arguments". If the
      arguments are not a JSON object, the agent does not call the tool.
   2. It changes each argument value to a string, as the MCP servlet does.
   3. It calls the tool by name through the registry (`IMcpToolRegistry.callTool`). The
      result is a [tool result](mcp-server.md#tool-results).
   4. It adds one message `{"role":"tool","tool_call_id":...,"content":...}` with the
      text of the tool result. It keeps the sources for the footer.
7. The agent does the next step with the longer list of messages (item 3).

A turn has a maximum of 10 steps (`MAX_STEPS`). After the last step, the turn fails.

A failed tool call does not stop the turn. The model gets the text, so that it can correct the
arguments and try again:

| Condition | Text for the model |
|-----------|--------------------|
| The tool call failed | The text of the tool result, for example `Error: division by zero` |
| The tool threw an exception | `Error: <message>` |
| No tool has that name | `Error: unknown tool '<name>'` |
| The arguments are not valid JSON, or not a JSON object. The tool did not run. | `Error: the arguments are not a valid JSON object, so the tool '<name>' did not run. The arguments start with: <maximum 200 characters>` |

For arguments that are not valid, the assistant message of the next step has `{}`. The reason: an endpoint can
parse this message and refuse the request. Not tested: which endpoints do this.

The result of a turn is a `TurnResult`. `isFailure()` tells an answer from a failure. A failure has a
cause (`getCause()`) and a text:

| Condition | Cause | Text |
|-----------|-------|------|
| The model endpoint is OpenRouter, and there is no API key | `NO_KEY` | `no API key. ...` |
| A request failed for a different reason | `ENDPOINT` | The text of the failure (see [Requests to the model endpoint](#requests-to-the-model-endpoint)) |
| The response is JSON with no `choices` | `NO_ANSWER` | `unexpected response format from the model endpoint` |
| `finish_reason` is `tool_calls`, but there is no tool call | `NO_ANSWER` | `tool_calls array is empty` |
| The model stopped early with no text | `NO_ANSWER` | `the model stopped (finish_reason=...) with no answer` |
| The model stopped with no text | `NO_ANSWER` | `the model gave an answer with no text` |
| The model called tools in each of the 10 steps | `STEP_LIMIT` | `maximum steps (10) reached without a final answer` |

The text of a failure has no `Error:` before it. The chat window shows it below `Failed:`, and `/llm/chat` sends it
in the field `error` with an [HTTP error status](#errors-of-llmchat). An exception from a fault in the code is not a
failure of the turn: it goes to the caller.

## References footer

The agent adds a **References** footer to each answer:

```
---
**References:** none
```

When the tool results of the answer have sources, the footer lists them. Only
`document_search` reports sources:

```
---
**References:**
- report.pdf
- notes.docx
```

`document_search` reports the document of each passage that it returns. Each name occurs one
time, in the sequence of the first passage.

The agent does not search the text of a tool for sources. Thus a line in a document that looks
like a citation, for example `[3] Smith, J. A study of caching.`, does not become a source.

The agent adds the footer only to the text of the answer. The conversation does not contain it.
`TurnResult.getSources()` gives the same documents as a list.

## HTTP endpoint /llm/chat

`POST /llm/chat` lets HTTP clients use the model with the tools. Each request is a new conversation
of one turn.

Request:

```json
{"message": "What tools do you have?", "model": "nvidia/nemotron-3.5-lightning:free"}
```

| Field | Required | Description |
|-------|----------|-------------|
| `message` | yes | The user message. It must not be empty. |
| `model` | no | A model ID for this request only. It has precedence over all other [sources](#precedence). A value with only spaces is no model. |

Response (HTTP 200):

```json
{"response": "I have these tools: ...\n\n---\n**References:** none"}
```

### Errors of /llm/chat

Each error has an HTTP error status and a JSON body with the field `error`:

```json
{"error": "no API key. Set OPENROUTER_API_KEY or -Dopenrouter.api.key, or save a key in the Settings dialog"}
```

| HTTP status | Condition | Text of `error` |
|-------------|-----------|-----------------|
| 400 | The body is not valid JSON. | `Request body must be valid JSON: ...` |
| 400 | `message` is missing or empty. | `Request body must be JSON with a 'message' field` |
| 400 | The `Content-Type` of the request has an unknown charset. | `Unknown charset in the Content-Type of the request` |
| 405 | The method is not `POST`. | `Use POST` |
| 413 | The body is larger than 1 MB. | `Request too large` |
| 500 | A fault in the code. The log shows the exception, but the response does not. | `Internal error. The log of the application shows the cause` |
| 502 | The turn failed with the cause `ENDPOINT`, `NO_ANSWER` or `STEP_LIMIT`. | The text of the failure (see [Turns and steps](#turns-and-steps)) |
| 503 | The turn failed with the cause `NO_KEY`. | The text of the failure |

A 503 tells you to set the API key of this application. For a 502, examine the text: the model endpoint failed, or it
gave no usable answer.

**The behavior changed on 2026-12-30.** Before, a failed turn gave HTTP 200, and the text of `response` started with
`Error: `. The 400 and 413 errors had the HTML error page of Jetty. A client that searches `response` for `Error` must
now examine the HTTP status. The successful response did not change.

`LlmChatServletTest` in `com.kk.pde.ds.mcp.llm/src_test/` checks each status and each body.

### Examples

To see the HTTP status, add `-i` to the command.

Example, macOS:

```bash
curl -s -X POST http://localhost:8080/llm/chat -H 'Content-Type: application/json' \
  -d '{"message":"hello"}'
```

Example, Windows `cmd.exe`:

```cmd
curl -s -X POST http://localhost:8080/llm/chat -H "Content-Type: application/json" -d "{\"message\":\"hello\"}"
```

For the full test procedure, refer to [mcp-server-testing.md](mcp-server-testing.md).

**Warning:** `/llm/chat` has no authentication. Each call uses your OpenRouter credits, also when
the key is only in the settings file.
Refer to [`../SECURITY.md`](../SECURITY.md).

## Chatbot window

The window "OSGi Chatbot" has three areas.

| Area | Controls |
|------|----------|
| Top bar | **Model** list (editable), **Refresh Models**, **Set Default**, **Settings** |
| Center | The messages. `You:` messages are blue, `Assistant:` messages use Markdown, `Failed:` messages are red, and status messages are gray. |
| Bottom | A text area with more than one line, **Clear** and **Send** |

### Startup

1. The window shows `Testing connection to <base URL>...`.
2. A `SwingWorker` calls `ModelFetcher` on a background thread.
3. If the list has models, the window shows `Connected! Loaded N tool-capable models.`
4. If there are no models, the window shows the cause. Refer to [Model list](#model-list).

### Model list

`ModelFetcher` gets the list from `{base}/models` through `ModelEndpoint`. It keeps
only the models whose `supported_parameters` contains `tools`. If a model has no
`supported_parameters` field (for example in LM Studio), `ModelFetcher` keeps it. The
list is in alphabetical sequence.

The request for the list is also the connection test. OpenRouter gives the list for an incorrect key too: on 2026-12-29,
`/models` gave HTTP 200 for a false key, and `/key` gave HTTP 401. Thus, for the default address of OpenRouter,
`ModelEndpoint` sends a request to `/key` first. If this request fails, the connection test fails, and no request for the list
goes out. A different base URL gets only the request for the list, because `/key` is a path of OpenRouter.

If there are no models, the window shows one of these texts. The connection test in the
**Settings** dialog shows the same texts.

| Condition | Text |
|-----------|------|
| The request failed. | `Connection failed: <text>`. For each `<text>`, refer to [Requests to the model endpoint](#requests-to-the-model-endpoint). |
| The endpoint answered, but it gave no model that supports tools. | `Connected, but the model endpoint has no models that support tools.` |

Examples of a failed request:

- An incorrect key: `Connection failed: the model endpoint gave HTTP 401: User not found.`
- No connection: `Connection failed: no answer from the model endpoint (java.net.ConnectException: ...)`
- No key for OpenRouter: `Connection failed: no API key. Set OPENROUTER_API_KEY or ...`

`ModelFetcherTest` in `com.kk.pde.ds.chatbot/src_test/` checks the first two examples and the empty
list with a small local server. `ModelEndpointTest` in `com.kk.pde.ds.openrouter/src_test/` checks the request to `/key`,
also with a local server. Not tested: the connection test against OpenRouter itself. A local server can accept an incorrect
key. Then the test shows `Connected!`.

- Type in the **Model** field to filter the list. The filter finds the text in any part
  of the model ID. Case is not important. The text is only a filter: when the field loses the focus, or when a
  message goes out, the field shows the model in use again. `ModelSelectorTest` checks this without a window. Not tested:
  a real change of the focus on the screen.
- Select a model in the list to use it in this run only. It is the [session model](#session-model-and-saved-model).
- Click **Set Default** to save the model in use. It goes into `settings/chatbot.properties`, and the
  other settings in the file stay.
- Click **Refresh Models** to get the list again.

**Note:** The **Model** field applies only a model that is in the list from `ModelFetcher`. To use a
model that is not in the list, save it in the **Settings** dialog.

### Send a message

1. Type the message.
2. Push **Enter** or click **Send**. To start a new line, push **Shift+Enter**.
3. The window shows `Thinking...`. The window disables **Send** and **Clear** until the end of the
   turn.
4. The answer shows below `Assistant:`. If the turn fails, the cause shows in red below `Failed:`. Your message
   stays visible above it, but it is not in the [conversation](#conversation). You can send it again.

The LLM call runs in a `SwingWorker`. Thus the window continues to respond during the
call.

## Settings dialog

Click **Settings** to open the modal dialog.

Each field shows only the value that is in `settings/chatbot.properties` when the dialog opens. The dialog
does not show a session model. An empty field means "no saved value". A grey hint under each field shows the value that the chatbot uses instead.

| Field | Contents |
|-------|----------|
| **API Key** | A password field with the saved key. When it is empty, the hint names the fallback source (`-Dopenrouter.api.key` or `OPENROUTER_API_KEY`). The hint never shows the key. |
| **Model** | The saved model ID. When it is empty, the hint shows the model from `-Dopenrouter.model`, `OPENROUTER_MODEL` or the default. |
| **Base URL** | The saved base URL. When it is empty, the hint shows the URL from `-Dopenrouter.base.url`, `OPENROUTER_BASE_URL` or the default. |

| Button | Action |
|--------|--------|
| **Test Connection** | Gets the model list with the values in the fields. For an empty field, `ModelEndpoint` uses the next source, as after a save. The dialog shows the number of tool-capable models, or the cause of the failure (refer to [Model list](#model-list)). It does not save. |
| **Cancel** | Closes the dialog. It does not save. |
| **Save** | Writes the three fields to `settings/chatbot.properties` exactly as shown, and applies them immediately. Then it closes the dialog. If the write fails, the dialog stays open and shows the cause. |

To delete a saved value, clear the field and click **Save**. The setting then uses `-D`, the
environment variable or the default again.

A key from `-D` or from `OPENROUTER_API_KEY` never goes into the file, because the dialog does
not show it. Only a key that you type into the field goes into the file, in plaintext.
`ChatConfigTest` in `com.kk.pde.ds.chatbot/src_test/` checks this behavior.

## Markdown in answers

`MarkdownStyler` changes the Markdown of an answer into styled text in a `JTextPane`. It
uses commonmark-java 0.21.0 and its GFM tables extension. The two jars are in the
`lib/` folder of `com.kk.pde.ds.chatbot`, and `Bundle-ClassPath` includes them.

| Markdown | Result in the window |
|----------|---------|
| Headings, bold, italic | Larger or styled text |
| Inline code, code blocks | Monospaced font with a different color |
| Block quotes | A different color |
| Bullet and numbered lists | Indented items |
| Thematic break (`---`) | A horizontal line of characters |
| Links | Link style. You cannot click them. |
| Images | The text `[<alt text>]`, or `[<address>]` when the image has no alt text. The window does not load images. |
| HTML | Plain text |
| GFM tables | Monospaced columns with ` \| ` and `-+-` separators |

The parse runs on a background thread. Only the insertion into the document runs on the
EDT. If the parse or the insertion fails, the window shows the answer as plain text and
logs a warning. This fallback is not tested: no test makes the parse fail.

`DarkTheme` sets the colors of the window and the `UIManager` defaults. `App` applies it
before it makes the first component.

## Conversation

A conversation is the messages that the model gets, in sequence. `Conversation` in `com.kk.pde.ds.mcp.llm`
owns them. `OpenRouterAgent.newConversation()` makes a new one.

| Member | Purpose |
|--------|---------|
| `send(userMessage, modelOverride, endpoint)` | Runs one turn and gives its `TurnResult`. An empty `modelOverride` uses the model of the endpoint. |
| `clear()` | Deletes all messages. |

- After an answer, the conversation also contains the user message, the assistant tool-call messages, the tool
  results and the answer.
- After a failure, the conversation has the same messages as before the turn. The user message and the tool messages of
  that turn are gone. This is also true after an exception. Thus the next request never has two user
  messages in sequence.
- For an answer, the conversation contains only the words of the model. The References footer and the note of an answer that the
  model cut short are texts of this application, so they are not in it.
- During a turn, `send()` and `clear()` throw an `IllegalStateException`. The window disables its buttons, so
  a user does not see this.
- Each request contains all messages of the conversation. The conversation has no size limit.

The chat window has one conversation (`ChatService`). **Clear** deletes its messages and the text in the
window. The window then shows `Conversation cleared.` The conversation is only in memory, so it is lost when the
product stops. `/llm/chat` does not use it: each request has its own conversation.

`ConversationTest` in `com.kk.pde.ds.mcp.llm/src_test/` checks these rules.

## Logging and privacy

The code logs these items at `INFO`, the default level:

- each chatbot message, and each full answer or failure (`ChatService`)
- each `/llm/chat` message (`LlmChatServlet`)
- each tool call with its arguments (`McpToolRegistry`)

`McpToolRegistry` logs the text of a tool result at `DEBUG`, and the text of a failed tool call at `WARN`. A tool result
can contain document text from `document_search`. At `DEBUG`, `OpenRouterAgent` also logs the JSON of each answer. The
code does not log the API key.

Refer to [`../SECURITY.md`](../SECURITY.md), items 4 and 5.

## Troubleshooting

For a failed turn, the table shows the text of the failure. The chat window shows it below `Failed:`. `/llm/chat`
sends it in the field `error`, with HTTP 503 for a missing API key and HTTP 502 for all other failures.

| Symptom | Cause | Correction |
|---------|-------|------------|
| `no API key. ...` | No key in the file, in `-D`, or in the environment, and the base URL is OpenRouter. | Set `OPENROUTER_API_KEY`, or use the **Settings** dialog. For a local server, set the base URL. |
| `the model endpoint gave HTTP ...: No endpoints found for <model>.` | OpenRouter does not supply that model now. | Select a different model. Refer to [The default model](#the-default-model). |
| `Connection failed: ...` | The text after the colon shows the cause, for example `HTTP 401` or `no answer from the model endpoint`. | Correct the key or the base URL in **Settings**. Click **Test Connection**. |
| `Connected, but the model endpoint has no models that support tools.` | The base URL and the key are not the problem. The endpoint has no model that the chat can use. | Add a model that supports tools to the endpoint, or set a different base URL. |
| The chat ignores `-Dopenrouter.model` or `OPENROUTER_MODEL`. | `settings/chatbot.properties` has a `model` value, or you selected a model in the list. | Clear the **Model** field in **Settings** and click **Save**. |
| `Not saved, and the earlier settings stay in use: ...` | The code cannot write or read `settings/chatbot.properties`. The text after the colon shows the cause. | Refer to [troubleshooting.md](troubleshooting.md#not-saved-and-the-earlier-settings-stay-in-use). |
| `maximum steps (10) reached without a final answer` | The model called tools in each of the 10 steps. | Ask a more specific question, or use a different model. |
| `the model gave an answer with no text` | The model stopped with no text. | Send the message again, or use a different model. |
| `(The model stopped early: finish_reason=length)` after the answer | The model used all its output tokens. | Ask for a shorter answer, or use a model with a larger output limit. |
| `the model endpoint gave HTTP ...: Provider returned error (... rate-limited upstream ...)` | The shared limit of a free model is full. | Wait one minute and try again, or select a different model. |
| `no answer from the model endpoint (...)` | No network connection, an incorrect base URL, or a timeout. The text in parentheses shows the cause. | Examine the base URL and the network. |
| `the request is not possible. ...` | The key or the base URL contains a character that is not permitted, for example a line break in the key. | Set the key and the base URL again. |

## Related documents

| Document | Contents |
|----------|----------|
| [mcp-server.md](mcp-server.md) | The MCP server, the tool registry and the 9 tools. |
| [mcp-server-testing.md](mcp-server-testing.md) | The manual test procedure, also for `/llm/chat`. |
| [rag-reference.md](rag-reference.md) | `document_search`, `ingest_documents` and the embeddings settings. |
| [`../SECURITY.md`](../SECURITY.md) | The known exposures of `/llm/chat`, the settings file and the logs. |
