# Security Notes

This project is an **educational OSGi showcase. Use it on a trusted computer and network only.** Its HTTP
surface (Felix Jetty on port 8080) has no authentication by design, so that you can try the demo
with no setup. It is **not safe on a network that other people use**. This document records the known exposures. It also tells you what to do before other
people can connect to any part of it.

## Network interfaces

The product does **not** limit its ports to `localhost`. On 2026-12-16, these ports listened on all network interfaces:

| Port | Process | Default address |
|------|---------|-----------------|
| 8080 | Main product and fat JAR (HTTP, WebConsole, Terminal, REST, MCP) | `*:8080` |
| 3288 | ECF host (`run-ecf-host`) | `*:3288` |
| 3289 | Spike master (`run-spike-master`) | `*:3289` |

Thus each device that can connect to your computer can use these ports. Examples are a different computer on the same Wi-Fi network or a device on the same VPN.
With port 8080, a device can log in to the WebConsole with `admin`/`admin` and run Gogo commands on the Terminal page.

To limit port 8080 to your computer, add this flag to the start command:

```bash
./distribution/scripts/run.sh -Dorg.apache.felix.http.host=127.0.0.1
java -Dorg.apache.felix.http.host=127.0.0.1 -jar fatjar/target/osgi-fatjar.jar
```

With the flag, port 8080 listened on `127.0.0.1:8080` only. We tested the product on Java 8 and the fat JAR on Java 21, both on macOS.
The flag has no effect on the ECF ports 3288 and 3289. A firewall can block them.

The build already includes the low-cost defences that are always useful. Every servlet has a
limit on the request-body size, so a single large POST cannot cause an out-of-memory error in the
shared Jetty. `http_fetch` does not follow redirects. This document records all other items below, but the code does not implement them.
This is by design.

## Known exposures (localhost-only assumptions)

| # | Surface | Exposure |
|---|---------|----------|
| 1 | `POST /mcp`, `POST /llm/chat` | **No authentication and no `Origin`/CSRF check.** Any client that can connect to port 8080 can call every registered MCP tool and use `/llm/chat`. This includes a malicious web page in a browser on the same machine, through a plain form POST. Each `/llm/chat` call uses your OpenRouter credits. This is also true when the key is only in the settings file of the chat window: `/llm/chat` reads this file since 2026-12-29. The embedding requests of `document_search` and `ingest_documents` use the same key. The response of a failed `/llm/chat` call contains the text of the failure. This text can contain the host name of the model endpoint and the text that the endpoint sent, but not the API key. For a fault in the code, the response contains no exception text and no stack trace. |
| 2 | `ingest_documents` MCP tool | The tool accepts **any absolute filesystem path**. There is no allowlist root. With #1, a remote caller can ingest any readable file (`/Users/you/Documents`, …). The caller can then read the file contents through `document_search`. This gives an arbitrary-file-read primitive. |
| 3 | `http_fetch` MCP tool | The tool checks only the URL scheme. It sends requests to **internal and link-local addresses** (`http://169.254.169.254/…`, `http://localhost:8080/system/console`). It does not follow redirects, but a caller can give an internal address directly. This gives an SSRF primitive. An attacker can use it through #1, or through prompt injection of the LLM. |
| 4 | `settings/chatbot.properties` | The user can type an API key in the Swing **Settings** dialog and save it. The dialog then writes the key to this file in **plaintext**. On macOS, a new file is readable for its owner only. On Windows, it has the permissions of its folder (not tested). A save keeps the permissions of a file that exists, also if other users can read it. The dialog shows the saved key again in the password field. Git ignores files with this name. A key from an environment variable or from `-D` does not go into the file. The dialog shows only the values that are in the file, and **Save** writes only the fields. **Set Default** writes only the model and keeps the key that is in the file. The code sends the key to the base URL that is set. Set only a base URL that you trust. |
| 5 | Logging | The code logs chat prompts, LLM responses and the arguments of each tool call at `INFO` (the default level). LLM responses can quote documents. Thus document contents can go into `consoleLog` and the log files. The text of a tool result (for example **retrieved document text**) goes to the log only at `DEBUG`. The text of a failed tool call and the error text of the model endpoint go to the log at `WARN`. `run.sh` and `run.bat` keep the console output in `logs/` (`CONSOLE_LOG=off` stops this). On macOS, only the owner can read these files. On Windows, the files have the permissions of their directory. The code does not log API keys. Java writes a key with a line break into its own error text, but the code hides this text. |
| 6 | Felix WebConsole | The WebConsole has the well-known demo credentials `admin`/`admin` (`distribution/configuration/config.ini`). |
| 7 | `/system/console/terminal` | The page runs Gogo commands and shows all console output of the application. The WebConsole login (`admin`/`admin`) is the only protection. A request that runs a command also needs a random token, which only the page has. The console output can contain secrets that the application prints. `/system/console/terminal/export` downloads the same output as one text file, behind the same login and with no token. A user who can log in can already install a bundle, so the page makes this access easier and does not add a new type. |
| 8 | ECF ports 3288 and 3289 | The ECF Generic provider reads Java-serialized messages, with no authentication. Each peer that connects can call the exported service. On the spike master, `requestShutdown()` stops the JVM (`System.exit`). |
| 9 | Libraries | These libraries contain known faults that stay: Felix WebConsole 4.3.16, Jetty 9.4.58, Commons FileUpload 1.5, Commons IO 2.11.0 and Logback 1.2.13. The jQuery 3.3.1 and jQuery UI 1.12.1 of the WebConsole also contain such faults. The [accepted faults file](distribution/sbom/accepted-faults.toml) gives the reason and a review date for each fault. The reasons apply to a product on a trusted computer, with no proxy in front of it. Refer to [Accept a known fault](docs/sbom.md#accept-a-known-fault). |

## Before you expose this outside localhost

Before other people can connect to any port of the product, do all of these steps:

1. **Add authentication to the HTTP surface.** Require a shared-secret header on `/mcp` and
   `/llm/chat`. Alternatively, use the basic-auth approach of the WebConsole.
2. Reject content types other than `application/json` on `/mcp` and `/llm/chat`.
3. Add an `Origin` allowlist to prevent browser CSRF.
4. **Limit `ingest_documents`** to a configured allowlist root. Resolve the real path. Make sure
   that the real path starts with the allowed directory.
5. Make the "path does not exist" errors less specific. An attacker must not use them to find
   which files exist.
6. **Limit `http_fetch`.** Resolve the host. **Block the private, loopback and link-local ranges**
   (10/8, 172.16/12, 192.168/16, 127/8, 169.254/16, `::1`, fc00::/7).
7. Done: `http_fetch` does not follow redirects. It returns the `Location` header of a redirect as text.
8. Do not save keys that come from an environment variable or from `-D`. The code does this now: the **Settings** dialog shows and saves only the values in the file.
9. When you save a key that the user typed, set file permissions for the owner only. In the
   dialog, show a placeholder, not the saved key.
10. **Change the log level of content logging** (chat text, tool arguments) to `DEBUG`. The text of a tool result already has this level.
11. **Change the WebConsole credentials** from `admin`/`admin`. Alternatively, remove the
    WebConsole from the product.
12. **Protect the Terminal page.** The password change of item 11 protects it. Alternatively, set
    `terminal.shell.enabled=false`. Then the page shows output only and runs no command. The output
    stays readable for each user who can log in.
13. **Limit the network interfaces.** If only your computer needs port 8080, start with
    `-Dorg.apache.felix.http.host=127.0.0.1` (see [Network interfaces](#network-interfaces)).
14. **Block the ECF ports** 3288 and 3289 with a firewall, or do not run the ECF and spike products on a shared network.
15. **Do not use a reverse proxy as the only protection of port 8080.** Jetty 9.4.58 has the known fault CVE-2026-2332.
    On 2026-12-31, the example in the description of this fault gave two responses to one request here. Thus a client can possibly
    send a request that the proxy does not see (not tested with a proxy). Also do item 1, so that the product itself
    examines each request.
16. **Examine each [accepted fault](distribution/sbom/accepted-faults.toml) again.** Its reason can be wrong when other people can connect.

The related code is in these bundles:

- `com.kk.pde.ds.mcp.server` (servlet + tools)
- `com.kk.pde.ds.openrouter` (`ModelEndpoint`: key, base URL, requests. `SavedSettings`: the settings file)
- `com.kk.pde.ds.mcp.llm` (agent + `/llm/chat`)
- `com.kk.pde.ds.chatbot` (`ChatConfig`, `SettingsDialog`)
- `com.kk.pde.ds.rag` (ingestion, embedding requests)
