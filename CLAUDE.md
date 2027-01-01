# CLAUDE.md

This file gives guidance to Claude Code (claude.ai/code) for the code in this repository.

## Project Overview

This project is an OSGi Declarative Services (DS) demo. Maven Tycho 5.0.4 builds it. It shows a
service-oriented architecture with separate API contracts, implementations and consumers. The
build makes a p2 repository and a product archive for each platform (Windows and macOS).

> **Security:** The HTTP surface (port 8080) has no authentication by design. It listens on **all network interfaces**, and so do the ECF ports 3288 and 3289. `-Dorg.apache.felix.http.host=127.0.0.1` limits port 8080 to this computer. [`SECURITY.md`](SECURITY.md) lists the known exposures (`/mcp`, `/llm/chat`, `ingest_documents`, `http_fetch`, the ECF ports). It also gives the checklist to complete before other people can connect.

## Documentation

Work is not complete until the documentation agrees with it. Update each document that describes your change, in the same
pull request. A document states only facts that a build, a test or a run showed, and marks each other fact as "not tested".
The results of a run go into the pull request, not into a document. **Read the
[documentation rules](docs/contributing.md#documentation-rules) before you edit a document and before you open a pull
request.** They tell which places to search, and how to write. `tools/doccheck/check-docs.sh` must exit 0.

Read the document of a topic before you change its code. `README.md` has the index of the documents.

| Topic | Read |
|-------|------|
| Branches, commits, pull requests, code rules, documentation rules, dependency updates | `docs/contributing.md` |
| CI jobs, build outputs, product archives, target platform, technology versions | `docs/build.md` |
| A build or a start that fails | `docs/troubleshooting.md` |
| Tests: select the tier, add them to a bundle, run them, read the results | `docs/testing.md` |
| Start methods, console log file (`logs/console-*.log`), debugging, OSGi console | `docs/running.md` |
| Known exposures of the HTTP surface and the ECF ports | `SECURITY.md` |
| DS components, hand-written XML, binding flow (`App` → `IGreet`) | `docs/declarative-services.md`, `docs/architecture.md` |
| REST endpoints | `docs/rest-api.md` |
| WebConsole, health checks, Terminal page (start level 1, before Gogo) | `docs/webconsole-and-health-checks.md`, `docs/webconsole-terminal.md` |
| MCP server, 9 tools, MCP client | `docs/mcp-server.md`, `docs/mcp-server-testing.md` |
| Model endpoint, LLM agent loop, chatbot, `openrouter.*` properties, `OPENROUTER_*` variables, default model | `docs/llm-and-chatbot.md` |
| RAG: formats, OCR (Tesseract CLI), limits, `rag.*` properties, why no Tika | `docs/rag-reference.md`, `docs/rag-design.md` |
| ECF remote services (ports 3288, 3289), EDEF, the pitfalls | `docs/ecf-remote-services.md` |
| Spike (multi-frame / multi-JVM UI) | `docs/spike-isolation-results.md` |
| Fat JAR | `docs/fat-jar.md` |
| SBOM of each product, known faults, accepted faults, Dependabot alerts | `docs/sbom.md`, `docs/sbom-closed-network.md`, `docs/sbom-gitlab.md` |
| A different Tycho or PDE project: tests, migration | `docs/adding-tests-to-a-tycho-project.md`, `docs/pde-to-tycho-migration.md` |
| The words of this project, for code, issues and documents | `GLOSSARY.md` |
| The reason for a decision. The designs from before 2026-12-29 | `docs/adr/`, `docs/superpowers/` |

## Build Commands

Use the Maven Wrapper `./mvnw` for all builds, not the system `mvn`. It pins the Maven version that CI uses. On Maven 3.10.2, the
full build fails (`docs/troubleshooting.md`).

```bash
# Full build with tests (CI adds --batch-mode --no-transfer-progress)
./mvnw clean verify

# Quick build without tests
./mvnw clean package -DskipTests

# Build specific modules. For a module with OSGi dependencies, also list its upstream modules (see Testing)
./mvnw clean package -pl com.kk.pde.ds.target,com.kk.pde.ds.api

# Continue a failed build from the distribution module. Maven finds the earlier
# modules in the local repository only, so run "./mvnw clean install -DskipTests" one time before.
./mvnw verify -rf :distribution

# Build the fat JAR and test its launcher (plain Maven, not in the reactor). It carries the built product,
# so do the full build first. CI runs this as a second step.
./mvnw -f fatjar clean package

# Test the pde2tycho tool (plain Maven, not in the reactor). CI runs this as a third step.
./mvnw -f tools/pde2tycho verify

# Test the SBOM tool (plain Maven, not in the reactor). CI runs this as a fourth step.
./mvnw -f tools/sbom verify

# Make the raw SBOM of each product. Then finish each one with tools/sbom (docs/sbom.md).
./mvnw clean package -DskipTests -Psbom
```

The build needs JDK 21 or later, because Tycho 5 runs on Java 21. CI uses Temurin 21. The main product runs on Java 8+.
The ECF and spike products need Java 17+. Their scripts stop with an error on an older Java.

## Testing

Tests are **inside the bundles**, in a `src_test/` folder that does not ship. The class name selects the tier: a plain JVM
runs `*Test` (tier 1), and a live Equinox runs `*IT` (tier 2). Follow `docs/testing.md` to add a test to a bundle. This
layout is the reference for a larger Tycho project, so keep it clean and easy to copy. The Javadoc of each test class is a
short tutorial.

```bash
./mvnw test                                          # tier 1 only, no Equinox boot

# One bundle: list the target module and its OSGi upstream bundles explicitly
./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp

# One class: tier 1 with surefire -Dtest on the test phase. Tier 2 with -Dit.test.
./mvnw test   -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp -Dtest=GreetHealthCheckTest
./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp -Dit.test=GreetServiceIT

# Line editor and settings rules of the Terminal page (JavaScript, Node 22, no packages). The Maven build does not run it.
node --test com.kk.pde.ds.webconsole.terminal/res_test/terminal-logic.test.js

# Rules of the SBOM page (JavaScript, Node 22, no packages). The Maven build does not run it.
node --test tools/sbom/src/test/js/sbom-page.test.js
```

- **`-pl <module> -am` does not work.** Maven cannot see OSGi manifest dependencies. Thus `-am`
  builds only the parent and fails with `requires osgi.bundle ... but it could not be found`.
- **Never use `src/test/java`** in a bundle. It is inside the source root `src/`, so Tycho compiles the tests into the bundle.
- **Trust the `Tests run:` totals.** Some tests write stack traces on purpose (`docs/testing.md`, C.8).
- **To get the JDK of CI**, put `JAVA_HOME=$(/usr/libexec/java_home -v 21)` before the command. Maven can use a different
  JDK than `java -version` shows.

## Conventions

- Work goes to `main` through a pull request from a `feat/*`, `fix/*`, `docs/*`, `ci/*` or `chore/*` branch. Commits have a
  conventional subject with a scope, for example `feat(rag): ...`. Read `docs/contributing.md` first.
- CI runs only for a pull request to `main` and a push to `main`. Read `docs/build.md` (Continuous integration) before you
  change the workflow, rename a job or add a Windows check.
- Dependency minimalism is a deliberate theme (hand-written JSON, OOXML read as a zip, Tesseract
  as a subprocess). Prefer this approach to a new library. Never add a dependency that needs slf4j 2.x.
- The DS component XML in `OSGI-INF/` is hand-written. SCR reads the XML, not the annotations. When
  you change `@Activate` or `@Deactivate`, also change the XML (see `tasks/lessons.md`).

## Module Structure

```
com.kk.pde.ds.target   → Target platform definition (Maven-sourced; Equinox 3.23 / 2025-03 line)
com.kk.pde.ds.api      → IGreet interface (service contract)
com.kk.pde.ds.imp      → Greet implementation (service provider)
com.kk.pde.ds.app      → App consumer (@Reference injection, starts Clock + Chatbot UI)
com.kk.pde.ds.rest     → REST API via HTTP Whiteboard (@Reference injection)
com.kk.pde.ds.webconsole.terminal → Terminal page for the Felix WebConsole (generic plugin: console output and Gogo commands)
com.kk.pde.ds.mcp.api  → MCP tool contract (IMcpTool, ToolResult, IMcpToolRegistry)
com.kk.pde.ds.mcp.server → MCP server (HTTP servlet + tool registry + 7 built-in tools)
com.kk.pde.ds.mcp.client → MCP client (one-shot daemon thread, stops with the bundle: calls echo, greet, system_info via HTTP/JSON-RPC)
com.kk.pde.ds.openrouter → Model endpoint module (plain classes): settings, HTTP exchange, failures, default chat model
com.kk.pde.ds.mcp.llm  → OpenRouter LLM bridge (conversations, turns with tool calls)
com.kk.pde.ds.chatbot  → Swing chatbot UI (model selection, one conversation, Markdown)
com.kk.pde.ds.rag      → Document Q&A (RAG): parse/chunk/embed/store + 2 tools
com.kk.pde.ds.ecf.api      → IRemoteGreet contract (ECF remote service interface)
com.kk.pde.ds.ecf.host     → RemoteGreetImpl exported as a remote service (ECF RSA)
com.kk.pde.ds.ecf.consumer → Imports IRemoteGreet via EDEF, @Reference injection
com.kk.pde.ds.spike.api    → Spike/experiment contract bundle
com.kk.pde.ds.spike.master → Spike master component
com.kk.pde.ds.spike.detail → Spike detail component
com.kk.pde.ds.feature  → Feature grouping all bundles
distribution           → p2 repository + product builds
settings/mcp.json      → MCP client config. The build copies it into the product. No code reads it.
fatjar                 → Fat JAR: carries the built main product and starts it (built separately, not in the reactor)
tools/pde2tycho        → PDE-workspace-to-Tycho migration CLI (plain Maven, not in the reactor)
tools/sbom             → SBOM tool: makes the finished SBOM of a product, scans it for known faults and shows it on an HTML page (plain Maven, not in the reactor)
tools/sbom/import-kit.ps1 → Makes the import kit for a closed network: scanner, fault data, generator (docs/sbom-closed-network.md)
tools/sbom/gitlab       → Example pipeline for GitLab with Windows runners, for a different project (docs/sbom-gitlab.md)
tools/sbom/folder-product → Test product of the SBOM tool: all bundles come from one folder (separate build, docs/sbom.md)
tools/doccheck          → Doc checks for CI: ASD-STE100 lint and relative links (check-docs.sh)
```

The MCP tool registry has 9 tools: 7 in `mcp.server` (`echo`, `greet`, `system_info`, `calculator`,
`date_time`, `bundle_list`, `http_fetch`) and 2 in `rag` (`document_search`, `ingest_documents`).


## Key Configuration Files

| File | Purpose |
|------|---------|
| `com.kk.pde.ds.target/*.target` | Target platform. Maven-location dependencies, no p2 repository URLs. Most locations use `includeDependencyDepth="none"` and list each bundle explicitly. Two locations use `includeDependencyDepth="infinite"`: Logback, and the test harness (`org.eclipse.core.runtime` + the Equinox launcher). Test libraries are *not* here. They are pom test dependencies. |
| `.github/workflows/build.yml` | CI on Temurin 21 (`docs/build.md`, Continuous integration) |
| `distribution/p2.product` | Main product definition (bundles, start levels) |
| `distribution/com.kk.pde.ds.ecf.host.product`, `distribution/com.kk.pde.ds.ecf.consumer.product` | ECF host and ECF consumer products |
| `distribution/com.kk.pde.ds.spike.master.product`, `distribution/com.kk.pde.ds.spike.detail.product` | Spike master and spike detail products |
| `distribution/category.xml` | p2 repository category structure |
| `distribution/sbom/project.json` | Project configuration of `tools/sbom`: the prefix of our own bundles, the license of the project, the locations of the two reviewed files below |
| `distribution/sbom/library-identities.json` | Library identity file: which public library a bundle is, or which hidden libraries it contains. When you change the version of a bundle in the `.target` file, or a browser file of `webconsole.terminal`, examine the entry again (`docs/sbom.md`). |
| `distribution/sbom/accepted-faults.toml` | Accepted faults file: the known faults that stay, each with a reason and a review date. It applies to all products. When you update a library, delete the entries of the faults that are gone. After the merge of a new entry, dismiss its Dependabot alerts (`docs/sbom.md`, A new alert). A reason states only facts that a person examined (`docs/sbom.md`). |
| `.github/dependency-snapshot.jq` | Converts the finished SBOMs to the snapshot that CI sends to GitHub. Do not change `correlator` or the name of `detector`: GitHub then also keeps the old snapshot (`docs/sbom.md`). |
| `distribution/scripts/launch-product.sh`, `distribution/scripts/launch-product.bat` | Launcher of the ECF and spike products. The 4 `run-ecf-*` and `run-spike-*` scripts give only the product, the label and the minimum Java version. Change a rule here, not in the scripts. `run.sh` and `run.bat` do not use it. |
| `*/META-INF/MANIFEST.MF` | OSGi bundle metadata |
| `*/OSGI-INF/*.xml` | DS component declarations (hand-written, see Conventions) |

## Run

> **Java:** the build needs JDK 21 or later. The main product runs on Java 8+. The ECF and spike products need Java 17+.

```bash
export OPENROUTER_API_KEY=your_key_here        # for the chatbot, /llm/chat and RAG embeddings
./distribution/scripts/run.sh                  # Windows: distribution\scripts\run.bat. -D flags go before -jar.
```

WebConsole: http://localhost:8080/system/console (`admin` / `admin`). REST: `curl http://localhost:8080/api/greet`.

## Agent skills

These settings are for the `mattpocock-skills` plugin.

### Issue tracker

Issues and specs are GitHub issues in `taetrus/p.osgi.ds`, which is public. Use the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default roles. Each label is equal to its role name. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.
