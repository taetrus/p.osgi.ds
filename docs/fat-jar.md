# Fat JAR

This document tells you how to build and run the application as one executable JAR. It also describes how the launcher starts the product that the JAR carries.

Contents:

- [Overview](#overview)
- [How it works](#how-it-works)
- [Start levels](#start-levels)
- [Build](#build)
- [Tests](#tests)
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

The `fatjar/` module puts the full application into one executable JAR. The JAR carries the `plugins/` and `configuration/` directories of the built product, and a small launcher. You do not need an installation or a product directory.

The fat JAR is a second delivery model, next to the p2 product. It is a plain Maven module, not a Tycho module. It is not part of the Tycho reactor.

---

## How it works

The launcher `com.kk.pde.ds.fatjar.Main` starts the product in the same way as the run script, in the same JVM:

1. It makes a new temporary directory (`osgi-fatjar-*`) and unpacks the directory `product/` of the JAR to it. An entry with a path outside of this directory stops the start.
2. It reads `configuration/config.ini`. It makes each relative path absolute (see [Relative paths](#relative-paths)).
3. It loads the framework JAR of the product (`org.eclipse.osgi_*.jar`) in a separate class loader.
4. It calls the main class of this JAR, `EclipseStarter`, with the arguments `-configuration <directory> -consoleLog -console`. The run script gives the same arguments.
5. When the JVM ends, a shutdown hook stops the framework and deletes the temporary directory. The hook waits a maximum of 10 seconds.

The bundles, the start levels, the framework properties and the logging configuration come from the product. The launcher has no copy of them. When you add a bundle to `p2.product`, build the product and then the JAR. No other change is necessary.

> **Why a separate class loader?** If the OSGi classes are on the application classpath, the `org.osgi.framework.*` packages exist there and in the system bundle. This breaks the OSGi resolver. `Main.java` has no `org.osgi` imports and calls `EclipseStarter` through reflection.

### Temporary directory

Each start uses its own directory in the directory for temporary files of Java (`java.io.tmpdir`):

- Two starts at the same time do not share files.
- A newer JAR never finds files of an older JAR.
- An interrupted start leaves no incomplete files for the next start.
- The framework writes its data in `configuration/` of this directory. Thus the data does not stay after the stop.

If you stop the process with `kill -9`, the shutdown hook does not run and the directory stays. You can delete it.

### Relative paths

The run script starts Java in the product directory, and `config.ini` has paths that are relative to this directory. A JVM cannot change its working directory. Thus the launcher gives the absolute path to the framework as a system property.

A value is a path if the product has a file or a directory with this name. Today these are two values:

| Property | Value in `config.ini` |
|----------|-----------------------|
| `logback.configurationFile` | `configuration/logback.xml` |
| `felix.fileinstall.dir` | `configuration/configs` (the health check settings) |

The paths of the bundles in `osgi.bundles` are relative to the framework JAR. Equinox resolves them.

The settings file of the chatbot (`settings/chatbot.properties`) is not a part of the JAR. It stays in the directory from which you start the JAR.

### Properties

A `-D` option has priority over `config.ini`, as in the product. Example: `-Dorg.osgi.service.http.port=9090`. Before 2026-12-29, the launcher had its own values, and this option had no effect.

The launcher sets only these properties itself. A `-D` option has priority over the XML properties:

| Property | Value |
|----------|-------|
| `osgi.console` | The value of `-Dosgi.console.port`. If it is not set, the console uses stdin and stdout. |
| `javax.xml.accessExternalDTD`, `javax.xml.accessExternalSchema`, `javax.xml.accessExternalStylesheet` | Empty, as in the run script. The XML parsers do not load external files. |

The launcher does not read the environment variables `OPENROUTER_API_KEY`, `OPENROUTER_MODEL` and `OPENROUTER_BASE_URL`, and it does not make system properties from them. The bundles read these variables themselves, as in the product. For the sequence of the sources, see [llm-and-chatbot.md](llm-and-chatbot.md#precedence).

### Contents of the JAR

The assembly descriptor (`fatjar/src/assembly/fatjar.xml`) puts these items into the JAR:

- The compiled `Main` class.
- The `plugins/` and `configuration/` directories of the built product, in `product/`. The descriptor leaves out the files that the framework writes to `configuration/` when you start the product.

The JAR contains only the main product. The ECF and spike bundles are not in it.

### Log letters on Windows

On code page 857, the log lines had the right letters on Java 8 and 17. On Java 21, letters that are not ASCII were wrong,
because the fat JAR has no script that gives the code page to Java. The launcher of 2026-12-29 uses the same rule for the charset, but these tests were not repeated with it. Give the code page on the command line:

```bat
java -Dsun.stdout.encoding=cp857 -jar fatjar\target\osgi-fatjar.jar
```

Use the number that `chcp` shows. With this property, the line was right on code page 857 and Java 21. On code page 932, use
`-Dconsole.charset=MS932`. This was also right on Java 21. Other code pages are not tested with the fat JAR.

---

## Start levels

The start levels come from the `config.ini` of the product. On 2026-12-29, the command `lb -s` showed the same 44 bundles in the running fat JAR and in the running product. Each bundle had the same state and the same start level. For the table, see [build.md](build.md#bundle-start-levels).

The bundles start in the sequence of the product: first level 1, then level 2, and so on. The libraries without automatic start (PDFBox, Logback, slf4j, commons) stay resolved.

Before 2026-12-29, the launcher had its own table, but its start levels had no effect. All bundles started in the sequence of their file names. If you use an older JAR, do not trust its start sequence.

---

## Build

Build the main project first. The fat JAR carries the built product, and its tests use the framework of the product.

1. Build all bundles and the product:

   ```bash
   ./mvnw clean verify
   ```

2. Build the fat JAR. This command also runs the tests of the launcher:

   ```bash
   ./mvnw -f fatjar clean package
   ```

On Windows, use `mvnw.cmd` in `cmd.exe` or `.\mvnw.cmd` in PowerShell instead of `./mvnw`.

Output: `fatjar/target/osgi-fatjar.jar`

The version of Equinox in the JAR is the version of the product. The target platform sets it (`com.kk.pde.ds.target/com.kk.pde.ds.target.target`). `fatjar/pom.xml` has no version of Equinox.

---

## Tests

The class `MainTest` in `fatjar/src/test/java` has the tests of the launcher. Each test makes a small product directory, packs it into a JAR and starts this JAR with `java -jar` from a different working directory. The product has the framework of the built product and four empty bundles. Thus the tests open no port and no window. The class `SmallFatJar` makes the product, and `Probe.java` is the code of its bundles.

The tests examine:

- The start sequence, the start levels, and a bundle without automatic start.
- The relative paths, the `-D` options, and `-Dosgi.console.port`. The environment variables that do not become system properties.
- The temporary directory: two starts at the same time, a normal stop and an interrupted start.
- An entry of the JAR with a path outside of the temporary directory.

Windows ends the process without the shutdown hook when a test interrupts the start, so this one test does not run on Windows.

If the main product is not built, the tests stop with `Build the main product first`. The step `-f fatjar clean package` of CI runs them on macOS (`build` job) and on Windows (`ps-build` phase). See [build.md](build.md#continuous-integration). The tests do not start the full JAR. That was a manual test:

- On 2026-12-29 on macOS, the full JAR started on Java 21. The REST endpoint, the WebConsole, the chat window and the clock window were available. On Java 8, it started without windows, and the REST endpoint and the WebConsole were available.
- On 2026-12-29 on macOS, the full JAR ran without windows on Java 21, with a small local test server as the model endpoint. The requests of the chat and of the document search used the values of the three `OPENROUTER_*` variables above.
- Not tested: this version of the full JAR on Windows.

---

## Run

macOS:

```bash
# Basic
java -jar fatjar/target/osgi-fatjar.jar

# With the API key for the chatbot and LLM features
OPENROUTER_API_KEY=your_key java -jar fatjar/target/osgi-fatjar.jar

# With a telnet console on port 5555
java -Dosgi.console.port=5555 -jar fatjar/target/osgi-fatjar.jar

# With the convenience script. If the JAR does not exist, it builds the main product
# (when that is missing too) and then the JAR, both with the Maven Wrapper and without tests.
# It gives its arguments to Java before -jar, for example -Dosgi.console.port=5555.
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

The commands `shutdown` and `exit` stop the framework, and then the JVM ends.

To use telnet, start the JAR with `-Dosgi.console.port=5555`. Then connect to port 5555 with telnet. With only a port number, telnet listens on all network interfaces, and it has no password. To limit it to this computer, use `-Dosgi.console.port=127.0.0.1:5555`.

---

## Platform notes

The same fat JAR is for macOS and Windows with Java 8 or newer. `Main` and the project bundles use Java 8 bytecode.

One JAR is sufficient for the two systems. The products differ only in files that the JAR does not carry: the run scripts, `eclipse.ini` and the p2 data. On 2026-12-29, a comparison of `plugins/` and `configuration/` in the two products showed no difference. If you add a bundle for one system only, this is not true any more. Then a JAR is for the system of its build only.

The `fatjar/pom.xml` file takes the built product for macOS. On Windows, a profile selects the Windows product:

| Build OS | Product directory |
|----------|----------------------|
| macOS (default, no profile) | `distribution/target/products/com.kk.pde.ds.product/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse` |
| Windows (profile `windows`) | `distribution/target/products/com.kk.pde.ds.product/win32/win32/x86_64` |

---

## Known gaps

- `fatjar/run.sh` is a bash script for macOS. On a different system it stops with an error. There is no Windows version. On Windows, build with `mvnw.cmd -f fatjar clean package` and start the JAR with `java -jar`.
