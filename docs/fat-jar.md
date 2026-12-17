# Fat JAR

This document tells you how to build and run the application as one executable JAR. It also describes how the launcher starts Equinox and how it differs from the p2 product.

Contents:

- [Overview](#overview)
- [How it works](#how-it-works)
- [Start levels](#start-levels)
- [Build](#build)
- [Run](#run)
- [Services available](#services-available)
- [OSGi console](#osgi-console)
- [Platform notes](#platform-notes)
- [Known gaps](#known-gaps)

Related documents:

- [build.md](build.md): the Tycho build, the target platform and the product definition.
- [running.md](running.md): how to run the p2 products.
- [architecture.md](architecture.md): component and service wiring.
- [../README.md](../README.md): project overview.
- [../SECURITY.md](../SECURITY.md): known exposures of the localhost HTTP surface.

---

## Overview

The `fatjar/` module puts the full application into one executable JAR. The JAR contains the Equinox framework, all JARs from the `plugins/` directory of the built product, and the configuration. You do not need an installation or a product directory.

The fat JAR is a second delivery model, next to the p2 product. It is a plain Maven module, not a Tycho module. It is not part of the Tycho reactor.

---

## How it works

`com.kk.pde.ds.fatjar.Main` starts an **embedded Equinox through reflection**:

1. `Main` extracts all bundle JARs from `bundles/` inside the fat JAR to a temporary directory (`osgi-fatjar-*`). It also extracts `configuration/`.
2. It sets the `logback.configurationFile` system property to the extracted `logback.xml`.
3. It loads the Equinox framework JAR (`org.eclipse.osgi_*.jar`) through a `URLClassLoader`. The OSGi classes stay off the application classpath.
4. It starts the framework with the `FrameworkFactory` SPI, through `ServiceLoader` and reflection.
5. It installs all bundles and sets the start levels from its own table. See [Start levels](#start-levels).
6. It starts the bundles, but not the fragments. Then it sets the framework start level to 4.
7. It waits for shutdown. A shutdown hook stops the framework and deletes the temporary directory.

> **Why reflection?** If you unpack Equinox onto the flat classpath, the `org.osgi.framework.*` packages are on the application classpath and in the system bundle. This breaks the OSGi resolver. With reflection, `Main.java` has no OSGi code: there are no `org.osgi` imports.

`Main` sets these framework properties:

| Property | Value |
|----------|-------|
| `osgi.noShutdown`, `eclipse.ignoreApp` | `true` |
| `org.osgi.framework.storage` | `osgi-cache` in the temporary directory, cleaned on first init |
| `org.osgi.framework.startlevel.beginning` | `4` |
| `osgi.console` | The value of `-Dosgi.console.port`. Empty means stdin and stdout. |
| `org.osgi.service.http.port` | `8080` |
| `felix.webconsole.username`, `felix.webconsole.password` | `admin`, `admin` |
| `felix.fileinstall.dir` | `configuration/configs` in the temporary directory |
| `openrouter.api.key`, `openrouter.model`, `openrouter.base.url` | From the `-D` system property. If the property is not set, from the environment variable (`OPENROUTER_API_KEY`, `OPENROUTER_MODEL`, `OPENROUTER_BASE_URL`). A value from the environment also becomes a system property, because the bundles read system properties. Before 2026-12-17, `OPENROUTER_MODEL` and `OPENROUTER_BASE_URL` had no effect in the fat JAR. |

The assembly descriptor (`fatjar/src/assembly/fatjar.xml`) puts these items into the JAR:

- The compiled `Main` class.
- All `*.jar` files from the `plugins/` directory of the built product, in `bundles/`.
- `fatjar/src/main/resources/configuration/logback.xml`. This file is not the same file as `distribution/configuration/logback.xml`. Both use the [log charset](running.md#log-charset). For Windows, refer to [Log letters on Windows](#log-letters-on-windows).
- The health check files `distribution/configuration/configs/*.config`, in `configuration/configs/`.

The JAR contains only the main product. The ECF and spike bundles are not in it.

### Log letters on Windows

On code page 857, the log lines had the right letters on Java 8 and 17. On Java 21, letters that are not ASCII were wrong,
because the fat JAR has no script that gives the code page to Java. Give it on the command line:

```bat
java -Dsun.stdout.encoding=cp857 -jar fatjar\target\osgi-fatjar.jar
```

Use the number that `chcp` shows. With this property, the line was right on code page 857 and Java 21. On code page 932, use
`-Dconsole.charset=MS932`. This was also right on Java 21. Other code pages are not tested with the fat JAR.

---

## Start levels

`Main` has its own start-level table. The table must match `p2.product`, and you keep it in step by hand. Each key is a jar file-name prefix, and the first matching key wins.

| Bundles | Fat JAR (`Main`) | Built product (`config.ini`) |
|---------|------------------|------------------------------|
| configadmin, metatype, webconsole.terminal | 1, start | 1, start |
| scr, service.component, service.component.annotations, util.function, util.promise, eventadmin, service.event, fileinstall, healthcheck.api, healthcheck.core | 2, start | 2, start |
| gogo.*, equinox.console, healthcheck.generalchecks, healthcheck.webconsoleplugin | 3, start | 3, start |
| http.jetty, http.servlet-api, webconsole, webconsole.plugins.ds, inventory | 4, start | 4, start. `p2.product` sets level 0, which means the default level 4. |
| api, imp, app, rest, mcp.api, mcp.server, mcp.client, mcp.llm, chatbot, rag | 4, start | 4, start |
| pdfbox, fontbox, commons-logging | 4, no start | 4, no start |
| logback (classic, core), slf4j, commons-fileupload, commons-io | 4, no start | 4, no start |

The two tables match. When `Main` installs a bundle that has no entry, it prints this warning:

```text
WARN: No start-level entry for <jar> (default level, auto-start). Add it to BUNDLE_CONFIG to match p2.product.
```

When you add a bundle to `p2.product`, add it to `BUNDLE_CONFIG` in `Main.java` too.

For the product table, see [build.md](build.md#bundle-start-levels).

---

## Build

Build the main project first. The fat JAR collects the bundles from the built product.

1. Build all bundles and the product:

   ```bash
   ./mvnw clean verify
   ```

2. Build the fat JAR:

   ```bash
   ./mvnw -f fatjar clean package
   ```

On Windows, use `mvnw.cmd` in `cmd.exe` or `.\mvnw.cmd` in PowerShell instead of `./mvnw`.

Output: `fatjar/target/osgi-fatjar.jar`

---

## Run

macOS and Linux:

```bash
# Basic
java -jar fatjar/target/osgi-fatjar.jar

# With the API key for the chatbot and LLM features
OPENROUTER_API_KEY=your_key java -jar fatjar/target/osgi-fatjar.jar

# With a telnet console on port 5555
java -Dosgi.console.port=5555 -jar fatjar/target/osgi-fatjar.jar

# With the convenience script. If the JAR does not exist, it builds the main product
# (when that is missing too) and then the JAR, both with the Maven Wrapper.
./fatjar/run.sh
```

Windows (cmd.exe):

```bat
java -jar fatjar\target\osgi-fatjar.jar

rem With the API key for the chatbot and LLM features
set OPENROUTER_API_KEY=your_key
java -jar fatjar\target\osgi-fatjar.jar
```

In PowerShell, set the variable with `$env:OPENROUTER_API_KEY = "your_key"`.

---

## Services available

The fat JAR gives the same services as the product build: WebConsole, REST, MCP and the chatbot.

| Service | URL |
|---------|-----|
| REST API | http://localhost:8080/api/greet |
| WebConsole | http://localhost:8080/system/console (admin/admin) |
| MCP server | http://localhost:8080/mcp |
| LLM chat | http://localhost:8080/llm/chat (POST) |

These endpoints have no authentication. The server listens on all network interfaces. Use it on a trusted network only, or add `-Dorg.apache.felix.http.host=127.0.0.1`. See [../SECURITY.md](../SECURITY.md).

---

## OSGi console

By default, the Gogo shell console uses stdin and stdout. Use `ss` to list the bundles. Use `scr:list` to examine the DS components.

For remote access, start the JAR with `-Dosgi.console.port=5555`. Then connect to port 5555 with telnet.

---

## Platform notes

The same fat JAR runs on macOS, Linux and Windows with Java 8 or newer. `Main` and the project bundles use Java 8 bytecode.

The `fatjar/pom.xml` file has OS profiles. Each profile finds the `plugins/` directory of the built product for the current operating system:

| Build OS | `plugins/` directory |
|----------|----------------------|
| macOS (default, no profile) | `distribution/target/products/com.kk.pde.ds.product/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse/plugins` |
| Linux (profile `linux`) | `distribution/target/products/com.kk.pde.ds.product/linux/gtk/x86_64/plugins` |
| Windows (profile `windows`) | `distribution/target/products/com.kk.pde.ds.product/win32/win32/x86_64/plugins` |

---

## Known gaps

- `fatjar/run.sh` is a bash script. There is no Windows version. On Windows, build with `mvnw.cmd -f fatjar clean package` and start the JAR with `java -jar`.
