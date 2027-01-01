# CLAUDE.md

This file gives guidance to Claude Code (claude.ai/code) for the code in this repository.

## Project Overview

This project is an OSGi Declarative Services (DS) demo. Maven Tycho 5.0.4 builds it. It shows a
service-oriented architecture with separate API contracts, implementations and consumers. The
build makes a p2 repository and a product archive for each platform (Windows and macOS).

> **Security:** The HTTP surface (port 8080) has no authentication by design. It listens on **all network interfaces**, and so do the ECF ports 3288 and 3289. `-Dorg.apache.felix.http.host=127.0.0.1` limits port 8080 to this computer. [`SECURITY.md`](SECURITY.md) lists the known exposures (`/mcp`, `/llm/chat`, `ingest_documents`, `http_fetch`, the ECF ports). It also gives the checklist to complete before other people can connect.

## Documentation Map

**Rule:** All documentation goes in `docs/`. Only `README.md`, `CLAUDE.md`, `SECURITY.md`, `LICENSE`
(MIT), `THIRD-PARTY.md`, `GLOSSARY.md` and `.out-of-scope/` stay in the root. The `mattpocock-skills` plugin makes the
last two when it needs them: the project terms and the rejected requests.
All documentation follows ASD-STE100 Simplified Technical English. Use the
`asd-ste100` skill. The design records in `docs/superpowers/` keep their original text, so this style rule does not
apply to them. Before you commit a doc change, run
`tools/doccheck/check-docs.sh` (STE lint and links). CI runs the same script.

**Rule: update the documentation after each work item.** Work is not complete until the documentation agrees with it.
1. After a change, find each document that describes what you changed. Search `README.md`, `CLAUDE.md`, `SECURITY.md`,
   `docs/*.md`, `.claude/skills/` and the comments in the poms and scripts. Search for the names, versions, commands,
   properties and error messages that you changed. Example: `git grep -n "4.0.13"`.
2. Update each of these documents in the same pull request as the change. Do not leave the update for a later pull request.
3. If you change a documented Windows command, also change its anchor in `.github/verify-windows/verify.ps1`.
4. A document must state only facts that a build, a test or a run showed. Mark each other fact as "not tested".
5. Run `tools/doccheck/check-docs.sh`. It must exit 0.
6. In the pull request description, list the documents that you updated. If no document needed an update, write the reason.

| File | Read it for |
|------|-------------|
| `README.md` | Entry page: feature overview, quick start, index of all docs |
| `SECURITY.md` | Known exposures of the unauthenticated HTTP surface and the ECF ports |
| `THIRD-PARTY.md` | Files from other projects in this repository, and their licenses |
| `docs/contributing.md` | Branches, commits, pull requests, tests and documentation rules for a change |
| `docs/architecture.md` | Component and service wiring diagram |
| `docs/build.md` | Requirements, build commands, CI, target platform, product definition, project structure |
| `docs/running.md` | Start methods, run scripts, configuration, logging, debugging, IDE setup, OSGi console |
| `docs/troubleshooting.md` | Symptoms, causes and fixes |
| `docs/fat-jar.md` | The single-file launcher |
| `docs/declarative-services.md` | DS components, hand-written `OSGI-INF` XML, binding flow |
| `docs/rest-api.md` | REST endpoints, limits and errors |
| `docs/webconsole-and-health-checks.md` | Felix WebConsole and health checks |
| `docs/webconsole-terminal.md` | The Terminal page of the WebConsole: console output, Gogo commands, properties, limits, themes and fonts, tests, manual test procedure |
| `docs/mcp-server.md` | MCP server, the 9 tools, MCP client, how to add a tool |
| `docs/llm-and-chatbot.md` | Model endpoint and its settings, LLM agent loop, `/llm/chat`, chatbot UI |
| `docs/ecf-remote-services.md` | Narrative "how and why" of the ECF remote services, with the bugs and the lessons |
| `docs/rag-design.md` | Narrative "how and why" of RAG, with the bugs and the lessons |
| `docs/rag-reference.md` | RAG configuration reference and verification record |
| `docs/mcp-server-testing.md` | Manual JSON-RPC test procedure for the MCP server |
| `docs/spike-isolation-results.md`, `docs/multi-jvm-isolation-journey.md`, `docs/monolith-to-multi-jvm-migration.md` | The spike: multi-frame / multi-JVM UI design and findings |
| `docs/multi-jvm-isolation-journey.html` | Visual version of the journey, in Turkish. Same story as the `.md`. |
| `docs/testing.md` | How to select tests, add them to a bundle, and run them (STE, with diagrams) |
| `docs/adding-tests-to-a-tycho-project.md` | How to apply the two-tier test layout to a different Tycho/PDE project (parent pom XML, steps for each bundle, troubleshooting by error message) |
| `docs/pde-to-tycho-migration.md` | How to migrate an Eclipse PDE workspace to Tycho with `tools/pde2tycho` (or by hand). Troubleshooting by error message. |
| `docs/sbom.md` | How to make the SBOM of each product: profile `sbom`, `tools/sbom`, configuration, library identity file, exit codes, the generator. How to identify hidden libraries and bundles from a folder. How to scan the SBOMs for known faults with no network (`scan`, import kit). How to accept a known fault, with a reason and a review date. How CI sends the libraries to GitHub for the Dependabot alerts |
| `docs/sbom-closed-network.md` | How to make the import kit with `tools/sbom/import-kit.ps1`. How to use it on a closed network: first import, monthly update, `settings.xml`, Maven mirror. Which requests the generator sends |
| `docs/sbom-gitlab.md` | The example pipeline for GitLab with Windows runners (`tools/sbom/gitlab/`), for a different project. The three jobs, the variables and the stored SBOMs of the old releases. How the exit code 4 gets to GitLab. What is not tested |
| `docs/claude-automation-recommendations.md` | Recommended Claude Code automations (hooks, subagents, skills, MCP servers) for this repository |
| `docs/agents/` | Instructions for the agent skills: issue tracker, triage labels, domain docs (see Agent skills) |
| `GLOSSARY.md` | The words of this project for the products and their libraries, the tools, the chat and the settings of the chat. Use them in code, issues and documents |
| `docs/adr/` | Architecture decision records: each decision and its reason |
| `docs/superpowers/specs/` | Design specs written before implementation. Each has a status banner. Topics: ECF remote services, spike multi-frame grid, Mockito in the test suites, two-tier test layout migration, pde2tycho, WebConsole terminal, terminal export, console log file |
| `docs/superpowers/plans/` | Implementation plans. Each has a status banner. Topics: Swing chatbot bundle, fat JAR, pde2tycho, Tycho 5 upgrade, WebConsole terminal, terminal export, console log file |
| `.claude/skills/pde2tycho/` | Project skill: migrate a PDE workspace to Tycho with `tools/pde2tycho` |

## Build Commands

Use the Maven Wrapper `./mvnw` for all builds. It pins the Maven version that CI uses (see Conventions).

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

Tests are **inside the bundles**, in a `src_test/` folder. The `.classpath` of the bundle declares
this folder `test="true"`. `build.properties` does not include it, so no test ships. The class
name selects the tier:

- `*Test` is tier 1. A plain JVM runs it through maven-surefire (phase `test`).
- `*IT` is tier 2. A live Equinox runs it through `tycho-surefire:plugin-test` (phase `integration-test`).

The Javadoc of each test class is a short tutorial. This layout is the reference for a larger Tycho
project. Keep it clean and easy to copy. The test count is only in `docs/build.md` (Statistics).
The list of test classes is in `docs/testing.md` (D.1).

```bash
./mvnw clean verify                                  # both tiers. CI runs this (JDK 21).
./mvnw test                                          # tier 1 only, no Equinox boot

# One bundle: list the target module and its OSGi upstream bundles explicitly
./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp

# One class: tier 1 with surefire -Dtest on the test phase. Tier 2 with -Dit.test.
./mvnw test   -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp -Dtest=GreetHealthCheckTest
./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp -Dit.test=GreetServiceIT

# Line editor and settings rules of the Terminal page (JavaScript, Node 22, no packages). The Maven build does not run it.
node --test com.kk.pde.ds.webconsole.terminal/res_test/terminal-logic.test.js
```

- **Add tests to a bundle:** follow `docs/testing.md`. Tier 1 needs `src_test/` with `test="true"` in
  `.classpath`, the test dependencies with no versions, and `maven-surefire-plugin` in the pom.
  Tier 2 also needs the steps for `tycho-surefire-plugin` in that document.
- **Never use `src/test/java`** here. The bundles use `source.. = src/`. Thus `src/test/java` is
  inside the production source root, and Tycho compiles the tests into the bundle.
- **`-pl <module> -am` does not work.** Maven cannot see OSGi manifest dependencies. Thus `-am`
  builds only the parent and fails with `requires osgi.bundle ... but it could not be found`.
- **Tycho applies the OSGi import rules to test code.** A test can use only the packages that the
  bundle imports (`Access restriction: The type ... is not accessible`).
- **After a failed test compile, use `clean`.** Stale output can give a wrong `cannot be resolved` error.
- **Local Maven can fork a different JDK than `java -version` shows.** Homebrew `mvn` uses its own
  OpenJDK when `JAVA_HOME` is not set. To get the CI JDK, run
  `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw clean verify`. This JDK difference is why the parent pom pins ByteBuddy.
- Expected log noise: a Mockito "self-attaching" warning, and one `The digest algorithms (sha-1) ...`
  warning for each target bundle. `McpToolRegistryTest` and `IngestDocumentsToolTest` also write 5 stack traces on purpose.
  Trust the `Tests run:` totals.
- Bundles with Swing components (`app`, `chatbot`, `spike.master`, `spike.detail`) run their tests with
  `-Djava.awt.headless=true`.
- Test libraries (JUnit, Mockito, ByteBuddy) are test-scope dependencies in the pom. They are not
  target-platform entries. They must never be in `distribution/target/products/**` or in a bundle jar.

Full detail: `docs/testing.md`. To apply the layout to a different project: `docs/adding-tests-to-a-tycho-project.md`.

## Conventions

- Commits: conventional subjects with a scope. Examples: `feat(rag): ...`, `fix(ecf): ...`,
  `test(spike): ...`, `docs(claude): ...`, `chore(serena): ...`.
- Work goes to `main` through PRs from `feat/*`, `fix/*`, `docs/*`, `ci/*` or `chore/*` branches. A branch protection
  rule on `main` requires the 4 CI jobs (`build`, `docs`, `pde2tycho-windows`, `windows-docs`) to pass before a merge.
  The rule needs no review, blocks force pushes and deletion of `main`, and also applies to admins.
- CI (`.github/workflows/build.yml`, Temurin 21) runs only for a pull request to `main` and a push to `main`.
  The job `build` (on macOS) does the full build. It also runs the tests of the fat JAR, pde2tycho and the SBOM tool.
  Then it runs `run_sh_test.sh` and the Node tests of the terminal page script.
  The job `docs` (on Linux) runs `check-docs.sh`. The job `pde2tycho-windows` runs the pde2tycho tests.
  The job `windows-docs` runs the Windows commands of the docs in 4 parallel phases, through `.github/verify-windows/verify.ps1`.
  The job `sbom` (on Windows) tests the SBOM tool and the script of the import kit. It makes the SBOM of each product and scans it for known faults. It does this again with the network blocked (`.github/verify-windows/closed-network.ps1`), with the commands of the example pipeline for GitLab (`gitlab-example.ps1`). A fault that is not in the accepted faults file gives only a warning. The job also tests a product whose bundles come from a folder. It is not a required check, because it reads from the Eclipse server and from the server with the fault data.
  The job `dependency-submission` sends the libraries of the products to the dependency graph of GitHub, only for a push to `main`. Only this job has the write permission for the repository. The job `sbom` makes its file with `.github/dependency-snapshot.jq`, also for a pull request.
  When you add a Windows check, change `expected` of its phase in the workflow. Details: `docs/build.md` (Continuous integration).
- A change of the base branch of a pull request does not start CI. Push a commit (for example a merge of `main`).
- Dependabot opens pull requests for the Actions and the poms. It cannot read the `.target` file. Update that file by hand.
  Its automatic security updates must stay off. Its alerts can include the libraries of the products (`docs/sbom.md`, Dependabot alerts for the libraries).
- On Maven 3.10.2, the full build of this repository fails at `com.kk.pde.ds.chatbot` (`Invalid Collect Request`).
  The wrapper pins Maven 3.9.16, the version that CI uses. Tycho 5.0.4 uses the path of each `Bundle-ClassPath` jar
  (`lib/commonmark-0.21.0.jar`) as a Maven classifier, and Maven Resolver 2.x refuses a `/` in a classifier
  (Tycho issue #6399). Do not use the system `mvn` of the runner. The fix status and the test with Tycho 5.0.5-SNAPSHOT
  are in `docs/troubleshooting.md` (Maven 3.10 cannot build this repository).
- Dependency minimalism is a deliberate theme (hand-written JSON, OOXML read as a zip, Tesseract
  as a subprocess). Prefer this approach to a new library. Never add a dependency that needs slf4j 2.x.
- The DS component XML in `OSGI-INF/` is hand-written. SCR reads the XML, not the annotations. When
  you change `@Activate` or `@Deactivate`, also change the XML (see `tasks/lessons.md`).
- Documentation: see the rule in the Documentation Map. The full contributor rules: `docs/contributing.md`.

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
tools/sbom             → SBOM tool: makes the finished SBOM of a product and scans it for known faults (plain Maven, not in the reactor)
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
| `.github/workflows/build.yml` | CI on Temurin 21 (see Conventions) |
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

## Run and topics

> **Java:** the build needs JDK 21 or later. The main product runs on Java 8+. The ECF and spike products need Java 17+.

```bash
export OPENROUTER_API_KEY=your_key_here        # for the chatbot, /llm/chat and RAG embeddings
./distribution/scripts/run.sh                  # Windows: distribution\scripts\run.bat. -D flags go before -jar.
```

WebConsole: http://localhost:8080/system/console (`admin` / `admin`). REST: `curl http://localhost:8080/api/greet`.

| Topic | Read |
|-------|------|
| Build outputs, product archives, target platform, technology versions | `docs/build.md` |
| Start methods, console log file (`logs/console-*.log`), debugging, OSGi console | `docs/running.md` |
| DS components, hand-written XML, binding flow (`App` → `IGreet`) | `docs/declarative-services.md`, `docs/architecture.md` |
| REST endpoints | `docs/rest-api.md` |
| WebConsole, health checks, Terminal page (start level 1, before Gogo) | `docs/webconsole-and-health-checks.md`, `docs/webconsole-terminal.md` |
| MCP server, 9 tools, MCP client | `docs/mcp-server.md` |
| Model endpoint, LLM agent loop, chatbot, `openrouter.*` properties, `OPENROUTER_*` variables, default model | `docs/llm-and-chatbot.md` |
| RAG: formats, OCR (Tesseract CLI), limits, `rag.*` properties, why no Tika | `docs/rag-reference.md`, `docs/rag-design.md` |
| ECF remote services (ports 3288, 3289), EDEF, the pitfalls | `docs/ecf-remote-services.md` |
| Spike (multi-frame / multi-JVM UI) | `docs/spike-isolation-results.md` |
| Fat JAR | `docs/fat-jar.md` |
| SBOM of each product | `docs/sbom.md`, `docs/sbom-closed-network.md`, `docs/sbom-gitlab.md` |

## Agent skills

These settings are for the `mattpocock-skills` plugin.

### Issue tracker

Issues and specs are GitHub issues in `taetrus/p.osgi.ds`, which is public. Use the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default roles. Each label is equal to its role name. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.
