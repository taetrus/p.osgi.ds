# Running the Application

This document tells you how to start, configure, log, debug and control the OSGi product. It covers the run scripts, the manual start, IDE use and the Gogo console.

## Contents

- [Requirements](#requirements)
- [Start the product](#start-the-product)
  - [Method 1: Run a script from the source tree](#method-1-run-a-script-from-the-source-tree)
  - [Method 2: Run a script from inside the product](#method-2-run-a-script-from-inside-the-product)
  - [Method 3: Manual start](#method-3-manual-start)
  - [Stop the product](#stop-the-product)
- [Run script details](#run-script-details)
- [Give arguments to the JVM](#give-arguments-to-the-jvm)
- [Product directory structure](#product-directory-structure)
- [Configuration](#configuration)
  - [config.ini](#configini)
  - [Felix File Install](#felix-file-install)
- [Logging](#logging)
- [Console log file](#console-log-file)
- [Remote debugging](#remote-debugging)
- [IDE integration](#ide-integration)
- [OSGi console commands](#osgi-console-commands)
- [Related documents](#related-documents)

## Requirements

- Java 8 or newer runs the main product. The run scripts use the `java` on your `PATH`. CI uses Java 21.
- The ECF and spike products need Java 17 or newer, because some of their Equinox bundles need `JavaSE-17`. On an older Java, the scripts of these products stop with an `ERROR` line and exit code 1. Without the script, the prompt shows on Java 8, but the ECF bundles do not resolve.
- JDK 21 or newer builds the product, because Tycho 5 runs on Java 21. For the build, refer to [build.md](build.md).
- The run scripts use the `java` command on your `PATH`.

## Start the product

### Method 1: Run a script from the source tree

This is the recommended method. You do not need to extract an archive. The script finds the built product directory for your operating system.

1. Build the product from the repository root:
   ```bash
   ./mvnw clean verify
   ```
2. Optional: set the API key for the chatbot and the LLM features. We recommend this step.

   macOS:
   ```bash
   export OPENROUTER_API_KEY=your_key_here
   ```
   Windows `cmd.exe`:
   ```cmd
   set OPENROUTER_API_KEY=your_key_here
   ```
3. Run the script from the repository root.

   macOS:
   ```bash
   ./distribution/scripts/run.sh
   ```
   Windows:
   ```cmd
   distribution\scripts\run.bat
   ```

You can also give the API key as a system property: `./distribution/scripts/run.sh -Dopenrouter.api.key=your_key`.

The environment variables `OPENROUTER_MODEL` and `OPENROUTER_BASE_URL` select a different chat model or a local server. `OPENROUTER_BASE_URL` also applies to the embedding requests of the document search. A local server needs no API key. Example for macOS: `OPENROUTER_BASE_URL=http://localhost:1234/v1 ./distribution/scripts/run.sh`. For all settings and their sequence, see [llm-and-chatbot.md](llm-and-chatbot.md#configuration).

### Method 2: Run a script from inside the product

The build copies the script into each product. The script finds `plugins/` next to it. macOS products contain only `run.sh`. Windows products contain only `run.bat`.

**macOS product.** The macOS build puts the product inside an `.app` bundle:
```bash
cd distribution/target/products/com.kk.pde.ds.product/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse
./run.sh
```

**Windows product:**
```cmd
cd distribution\target\products\com.kk.pde.ds.product\win32\win32\x86_64
run.bat
```

The product archives contain the same directories:

- `distribution/target/products/com.kk.pde.ds.product-macosx.cocoa.x86_64.tar.gz`
- `distribution/target/products/com.kk.pde.ds.product-win32.win32.x86_64.zip`

The build keeps the `755` mode on `run.sh` in the macOS archive.

### Method 3: Manual start

1. Go to a product directory. This is the directory that contains `plugins/` and `configuration/`.
2. Run this command:
   ```bash
   java -jar plugins/org.eclipse.osgi_*.jar \
        -configuration configuration \
        -console \
        -consoleLog
   ```

**Important:** the `-configuration configuration` flag is necessary. It tells the OSGi framework where `config.ini` is.

The manual command does not set the three `-Djavax.xml.accessExternal*=` flags. The run scripts set them. Refer to [Run script details](#run-script-details).

### Stop the product

Use one of these methods:

- Type `exit` at the `g!` prompt. Equinox asks `Really want to stop Equinox? (y/n; default=y)`. Type `y`.
- From a different terminal, run `pkill -f <product-id>`. For example: `pkill -f com.kk.pde.ds.product`. The run scripts give the absolute path of the OSGi jar to `-jar`. That path contains the product ID, so `pkill -f` finds the process.

`config.ini` sets `osgi.noShutdown=true`. Thus the framework continues to run after the start sequence.

## Run script details

The two scripts are `distribution/scripts/run.sh` and `distribution/scripts/run.bat`. They do these steps:

1. `run.sh` examines the system. On a system that is not macOS, it stops with `ERROR: Unsupported OS`. The message tells you to use `run.bat` on Windows. The ECF and spike shell scripts do the same check.
2. If `plugins/` is next to the script, the script runs from inside a product. It uses the script directory as the product directory.
3. If not, the script runs from `distribution/scripts/` in the source tree. `run.sh` uses the built macOS product, and `run.bat` uses the built Windows product.
4. The script finds `plugins/org.eclipse.osgi_*.jar`. If there is no jar, it shows an error and tells you to build first.
5. The script changes to the product directory, makes the [console log file](#console-log-file) and starts Java.

The Java command is the same in the two scripts. `run.bat` also gives the code page of the console to Java.

```bash
# run.sh ("$@" carries your arguments; run.bat uses %*)
OFFLINE_XML="-Djavax.xml.accessExternalDTD= -Djavax.xml.accessExternalSchema= -Djavax.xml.accessExternalStylesheet="
java $OFFLINE_XML "$@" -jar "$OSGI_JAR" -configuration configuration -console -consoleLog
```

- The `OFFLINE_XML` flags stop the XML parsers from downloading external DTDs, schemas and stylesheets. Document parsing stays offline.
- The scripts put all your arguments **before** `-jar`. Thus `-D` flags and other JVM options get to the JVM. The Equinox launcher arguments stay after the jar.
- Only `run.sh` and `run.bat` set the `OFFLINE_XML` flags.

### Scripts of the ECF and spike products

The ECF and spike demos have their own scripts in `distribution/scripts/`: `run-ecf-host`, `run-ecf-consumer`, `run-spike-master` and `run-spike-detail`. For the procedures, refer to [ecf-remote-services.md](ecf-remote-services.md) and [spike-isolation-results.md](spike-isolation-results.md).

Each script gives only three values:

| Value | Example |
|-------|---------|
| `PRODUCT_UID`: the ID of the product | `com.kk.pde.ds.ecf.host.product` |
| `PRODUCT_LABEL`: the text in the `Starting ...` line | `ECF HOST` |
| `MIN_JAVA`: the minimum Java version | `17` |

The script then starts the launcher, which has all the rules: `launch-product.sh` on macOS and `launch-product.bat` on Windows. To change a rule, change it in these two files. Do not start the launcher directly.

The launcher does steps 1 to 4 of the list above. Then it does these steps:

1. It examines the Java version. If the `java` on your `PATH` is older than `MIN_JAVA`, it stops with an `ERROR` line and exit code 1.
2. On Windows, it finds the code page of the console for Java.
3. It changes to the product directory and starts Java. It makes no console log file and does not set the `OFFLINE_XML` flags.

To add a script for a new product, copy one of the four scripts (`.sh` and `.bat`) and change the values. Then add a `launched-product-files` line to `distribution/pom.xml`. The build copies the script and the launcher into the product. The build fails if one of these files is missing.

## Give arguments to the JVM

The scripts send each argument to the JVM.

```bash
# Give system properties
./distribution/scripts/run.sh -Drag.docs.dir=/path/to/your/documents

# Give JVM options
./distribution/scripts/run.sh -Xmx512m -Xms256m
```

Put an argument with a space or a special character in quotes. In `cmd.exe`, this is also necessary for `^` and `&`. Example: `run.bat "-Dkey=a^b"`.

A `-D` flag on the command line overrides the same key in `config.ini`. For example, `-Dorg.osgi.service.http.port=8081` moves the HTTP server to port 8081. The `com.kk.pde.ds.mcp.client` bundle connects to `http://localhost:8080/mcp` by default. On a different port, also set `-Dmcp.server.url=http://localhost:8081/mcp`. If you do not, the client logs `Failed to connect to MCP server`. The other features continue to operate.

## Product directory structure

Windows (`win32/win32/x86_64/`):

```
x86_64/
├── plugins/                    # OSGi bundles (org.eclipse.osgi_3.23.0.*.jar, ...)
├── configuration/              # Framework configuration
│   ├── config.ini              # OSGi config
│   ├── logback.xml             # Logging config
│   └── configs/                # Health check configs
│       └── *.config               # 6 health check files
├── settings/
│   └── mcp.json                # MCP client config (not read by the application)
├── p2/, artifacts.xml, eclipse.ini
├── logs/                       # Console log files, after the first start
└── run.bat, console-charset.bat, console-tee.ps1
```

macOS (`macosx/cocoa/x86_64/`):

```
x86_64/
└── Eclipse.app/Contents/Eclipse/
    ├── plugins/
    ├── configuration/          # config.ini, logback.xml, configs/*.config
    ├── logs/                   # Console log files, after the first start
    ├── settings/
    │   └── mcp.json            # MCP client config (not read by the application)
    └── run.sh
```

The chatbot writes `settings/chatbot.properties` in the working directory. `/llm/chat` reads it. With `run.sh` on macOS, that is `Eclipse.app/Contents/Eclipse/settings/`, next to `mcp.json`.

## Configuration

### config.ini

The source file is `distribution/configuration/config.ini`. The build puts it in `configuration/` of each product.

| Key | Value | Purpose |
|-----|-------|---------|
| `osgi.bundles.defaultStartLevel` | `4` | Default start level of the bundles |
| `eclipse.ignoreApp` | `true` | Do not start an Eclipse application |
| `osgi.noShutdown` | `true` | Keep the framework on after the start sequence |
| `logback.configurationFile` | `configuration/logback.xml` | Logback configuration file |
| `org.osgi.service.http.port` | `8080` | Felix HTTP port |
| `org.apache.felix.http.enable` | `true` | Enable the Felix HTTP service |
| `felix.webconsole.username` | `admin` | WebConsole user name |
| `felix.webconsole.password` | `admin` | WebConsole password |
| `felix.fileinstall.*` | Refer to the next section | Felix File Install |

For the WebConsole and the health checks, refer to [webconsole-and-health-checks.md](webconsole-and-health-checks.md).

The Terminal page of the WebConsole reads three more properties. You can set them in `config.ini` or with `-D`:

| Property | Default | Meaning |
|----------|---------|---------|
| `terminal.scrollback.lines` | `50000` | Lines in the server buffer and in the browser scrollback |
| `terminal.shell.enabled` | `true` | `false` makes the page read-only (no commands) |
| `terminal.prompt` | `osgi> ` | The prompt text on the page |

For the page, refer to [webconsole-terminal.md](webconsole-terminal.md).

### Felix File Install

Felix File Install loads OSGi configurations from files. These lines in `config.ini` configure it:

```properties
felix.fileinstall.dir=configuration/configs
felix.fileinstall.poll=5000
felix.fileinstall.log.level=3
felix.fileinstall.noInitialDelay=true
```

| Setting | Value | Description |
|---------|-------|-------------|
| `dir` | `configuration/configs` | Directory to monitor for `.cfg` and `.config` files |
| `poll` | `5000` | Poll interval in milliseconds |
| `log.level` | `3` | Log level (DEBUG) |
| `noInitialDelay` | `true` | Process the files immediately at startup |

**How File Install works:**

1. File Install monitors the `configuration/configs/` directory.
2. At startup and every 5 seconds, it scans for `.cfg` and `.config` files.
3. It creates or updates OSGi configurations through Config Admin.
4. The health check bundles receive the configurations and create the checks.

**To add a health check:**

1. Create a `.config` file in `distribution/configuration/configs/`.
2. Use the factory PID name format: `<factory.pid>-<instance>.config`.
3. Build the product again. As an alternative, copy the file into `configuration/configs/` of the running product.

Example for a bundle check:

```properties
# org.apache.felix.hc.generalchecks.BundlesStartedCheck-custom.config
hc.name="Custom Bundle Check"
hc.tags=["custom"]
includesRegex="my[.]custom[.]bundle"
```

The file uses the typed `.config` format: quotes for strings, square brackets for arrays. For the property names of each check type, see [webconsole-and-health-checks.md](webconsole-and-health-checks.md#file-based-health-checks).

## Logging

The source file is `distribution/configuration/logback.xml`. The build copies it into `configuration/` of each product. `config.ini` sets `logback.configurationFile=configuration/logback.xml`, so you do not need a `-D` flag.

```xml
<?xml version="1.0" encoding="UTF-8"?>
<configuration>
    <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
        <encoder>
            <charset>${console.charset:-${sun.stdout.encoding:-${file.encoding}}}</charset>
            <pattern>%d{HH:mm:ss.SSS} [%thread] %-5level %logger{36} - %msg%n</pattern>
        </encoder>
    </appender>

    <!-- Set default logging level to INFO -->
    <root level="INFO">
        <appender-ref ref="CONSOLE" />
    </root>

    <!-- Application packages at INFO level -->
    <logger name="com.kk.pde.ds" level="INFO" />

    <!-- Felix and OSGi at WARN to reduce noise -->
    <logger name="org.apache.felix" level="WARN" />
    <logger name="org.eclipse.jetty" level="WARN" />
</configuration>
```

### Log charset

Logback uses the charset in the system property `console.charset`. If it is not set, Logback uses `sun.stdout.encoding`, and then the default charset of Java. On Windows, `run.bat` and the `.bat` scripts of the ECF and spike products set one of the two properties to the code page of the console. `run.bat` does this with and without the console log file. The helper script `console-charset.bat` finds the code page. Thus the log lines have the right letters on the screen, in the console log file and on the Terminal page.

- A letter that the code page does not have becomes `?`. Example: `ğ` on code page 437. To keep all letters, run `chcp 65001` before `run.bat`.
- On the code pages 932, 949 and 950, the scripts set `console.charset` (`MS932`, `MS949`, `MS950`). Java cannot load these charsets at its start, so `System.out` itself keeps the default charset of Java. Only Logback and the Terminal page use `console.charset`.
- The fat JAR has no script, so nothing sets the property. Refer to [fat-jar.md](fat-jar.md#log-letters-on-windows).
- `run.sh` does not set the properties. The bytes of the log lines were the same as with no `<charset>` (macOS, with and without a UTF-8 locale).
- The second property is not `stdout.encoding`: on Java 21 that is `US-ASCII` with `LANG=C`, and the log lines would lose letters.

### Log levels

| Logger | Level | Purpose |
|--------|-------|---------|
| Root | INFO | Default for all loggers |
| `com.kk.pde.ds.*` | INFO | Application packages |
| `org.apache.felix.*` | WARN | Less Felix output |
| `org.eclipse.jetty.*` | WARN | Less Jetty output |

### Log format

```
HH:mm:ss.SSS [thread] LEVEL logger - message
```

Example lines. The time and the thread names change from run to run.

```
19:34:01.925 [Start Level: Equinox Container: 75deedb3-...] INFO  com.kk.pde.ds.imp.Greet - Greet.start()
19:34:01.928 [Start Level: Equinox Container: 75deedb3-...] INFO  com.kk.pde.ds.app.App - App.start()
19:34:01.928 [Start Level: Equinox Container: 75deedb3-...] INFO  com.kk.pde.ds.imp.Greet - Hello world!
```

Some framework messages do not go through Logback. The `-consoleLog` flag writes them to the console in the Equinox format (`!ENTRY ...`, `!MESSAGE ...`).

### Change the log levels

1. Open `logback.xml` in the `configuration/` directory of the product.
2. Add or change a `<logger>` line:
   ```xml
   <!-- Enable DEBUG for application -->
   <logger name="com.kk.pde.ds" level="DEBUG" />

   <!-- Enable DEBUG for specific class -->
   <logger name="com.kk.pde.ds.imp.GreetHealthCheck" level="DEBUG" />
   ```
3. Start the product again.

## Console log file

`run.sh` and `run.bat` keep the full console output of each run in a file. Thus the errors stay available after a crash or a restart. The file has Logback lines, `System.out`, `System.err`, Gogo output and the messages of the JVM. It does not have the keys that you type.

The ECF and spike scripts, the fat JAR and the manual start (Method 3) make no file.

- **File:** `logs/console-<yyyyMMdd-HHmmss>.log` in the product directory. The script prints the path at the start. On macOS, the product directory is `Eclipse.app/Contents/Eclipse`.
- **Old files:** each start makes a new file. The newest 5 old files stay, and also each file that a running instance has open. The script deletes the other old files. It does not touch files with a different name form. `run.sh` uses `lsof` to find open files.
- **Size:** the file of one run has no size limit.
- **Permissions:** on macOS, only the owner can read the file. A new directory gets the usual mode of the caller.
- **Exit code:** the exit code of the script is the exit code of Java. On Windows, this is not so after `Ctrl+C` and the answer `Y`. Refer to the effects below.

Two environment variables control the file:

| Variable | Default | Purpose |
|----------|---------|---------|
| `CONSOLE_LOG_DIR` | `logs` in the product directory | A different directory. A relative path is relative to the directory where you start the script. |
| `CONSOLE_LOG` | Not set | `off` starts the product without the file. |

These are environment variables because the scripts send all arguments to the JVM.

> **Note:** each build that makes the product also deletes its `logs/`, with or without `clean`. To keep the files, set `CONSOLE_LOG_DIR` to a directory outside `target/`. Read or copy a log before you build again.

Example on macOS:

```bash
CONSOLE_LOG_DIR="$HOME/osgi-logs" ./distribution/scripts/run.sh
```

Effects:

- `System.out` and `System.err` go to the same pipe. A redirect of the script (`2> err.txt`) no longer separates them. To separate them, set `CONSOLE_LOG=off`.
- If the script cannot make the file, it prints one `WARNING: cannot write the console log in <directory>` and starts the product without it.
- On Windows, `console-tee.ps1` writes the file. It needs Windows PowerShell. `run.bat` starts PowerShell two times, so the start is slower. The file has the code page of the console: `System.out`, `System.err` and the Logback lines. On the code pages 932, 949 and 950, only the Logback lines have the code page. `System.out` uses the default charset of Java.
- On Windows, text that is not ASCII comes back wrong when you type it at the `g!` prompt. This is also so without the file and on code page 65001. Example: `echo ğ`. The cause is in the bytecode of Gogo (shell 1.1.4, runtime 1.1.6). Gogo reads each byte as one character. It prints in the default charset of Java. No property changes this. The Terminal page does not have this problem for `äöü` and `ğüşıöç`. Refer to [its Windows check](webconsole-terminal.md#check-the-terminal-on-windows).
- On Windows, `Ctrl+C` stops Java, and then `cmd` asks `Terminate batch job (Y/N)?`. Java has already stopped. The log is complete with each answer:
  - `N`: the exit code in `cmd` is the exit code of Java (130).
  - `Y`: `cmd` stops the script before its end. The exit code was 0 in `cmd` (130 with `CONSOLE_LOG=off`) and 255 in PowerShell. One small file `console-tee-<ID>.tmp` stays in `%TEMP%`. A later start deletes these files when they are older than one day.

Test status on 2026-12-01:

- `distribution/scripts_test/run_sh_test.sh` (macOS) and `run_bat_test.ps1` (Windows) passed. They use a fake `java`.
- The real product ran on macOS. After `kill -9` (exit code 137) and after `Ctrl+C` (exit code 130), the file had the output. No process stayed. With a fake `java`, the file also had the lines after SIGTERM, SIGHUP and SIGQUIT to the process group (macOS).
- The real product ran on Windows on the CI runner, with no interactive console.
- On Windows, `run.bat` ran with a small Java program in place of the product. After `Ctrl+C` and after a forced stop of Java, the file had the output. The console showed `äöü` as `äöü` with code page 437 on Java 8, 17 and 21. See the [design](superpowers/specs/2026-11-29-console-log-file-design.md).
- The real product ran on Windows on the CI runner in an interactive console (ConPTY, Java 21). After the commands `ss` and `echo`, the test sent the `Ctrl+C` key. It did this 3 times in `cmd` with `Y`, 2 times in `cmd` with `N`, and 2 times in PowerShell with `Y`. Each time, the file had the output of the commands and the last line of the shell. No process stayed, and port 8080 was free.
- On Windows in an interactive console (ConPTY), `run.bat` ran with the small Java program on code page 857. The console and the file showed `ğĞşŞıİüÜöÖçÇ` on Java 8, 17 and 21.
- The real product ran there on code page 857 (Java 8, 17 and 21). On Java 21 it also ran on 437, 1254, 65001 and 932. A Logback line with the same letters was right on 857, 1254 and 65001: on the screen, in the file and on the Terminal page. On 437 the letters `ğĞşŞıİ` became `?`. On 932 the line was wrong.
- Those runs did not have the property `console.charset`. With it, the real product ran on 932, 949 and 950 on Java 8, 17 and 21, with and without the file (18 runs). A Logback line with letters of the code page (`あ漢`, `가한`, `中文`) was right on the screen, on the Terminal page and in the file.
- The real product also ran on Java 21 on 437, 850, 852, 857, 866, 1250, 1251, 1252, 1253, 1254 and 65001. A line with letters of the code page was right in the three places.
- The test sent `Ctrl+C` to the real product in `cmd` and in PowerShell, with `Y` and with `N`. It did this on Java 8, 17 and 21 (12 runs). Each time, the file had the last line of the shell. No process stayed, and port 8080 was free. The exit code in PowerShell was 130 with `N` and 255 with `Y`.
- A full disk (Windows and macOS, Java 21): the product continued, and the screen showed all later lines. One message showed that the disk is full. The last of these lines was not in the file. After the disk had space again, the file received new lines on macOS only. On Windows it received none for the rest of the run.
- A person used a physical keyboard on a Windows PC (10.0.26300, code page 437, Java 25) in PowerShell. Backspace worked. `echo ğüşıöç` came back wrong at `g!` and right on the Terminal page. After `Ctrl+C` and `Y`, the file had the last line of the shell. No process stayed, and port 8080 was free.
- On the same PC, the test sent `Ctrl+C` through a remote terminal in `cmd` and PowerShell, with `Y` and with `N`. The four files were complete. The exit codes were 0 (`cmd`) and 255 (PowerShell) with `Y`, and 130 with `N`.
- The ECF and spike products ran in an interactive console (ConPTY) with their `.bat` scripts. They ran on 857 and 932 on Java 17 and 21, and on 1254 on Java 21 (20 runs). The Logback lines with letters of the code page were right.
- The ECF and spike scripts stopped with the error on Java 8 (macOS and Windows) and on Java 11 (Windows). They started the products on Java 17 (macOS and Windows) and Java 21 (Windows).
- On 2026-12-29, the launcher `launch-product` replaced the rules in these scripts. With it, the four shell scripts found the real products on macOS. On Java 17 and 21 they loaded the main class of the framework (`--dry-run`). They stopped with the error on Java 8. The real ECF consumer ran on Java 21 and received typed commands and an argument with a space and a `^`.
- Not tested with the launcher: the real ECF host and the real spike products in full operation, and a real product on Windows.
- Not tested: a physical keyboard in `cmd` or with the answer `N`, and other code pages.

## Remote debugging

### Enable JDWP

Add the debug agent to the Java command:

```bash
java -agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=5005 \
     -jar plugins/org.eclipse.osgi_*.jar \
     -configuration configuration \
     -console \
     -consoleLog
```

| Parameter | Value | Description |
|-----------|-------|-------------|
| `transport` | `dt_socket` | Use the socket transport |
| `server` | `y` | Operate as the debug server |
| `suspend` | `n` | Do not wait for the debugger. Use `y` to stop the JVM until a debugger attaches. |
| `address` | `5005` | Debug port |

### Use the run script with the debug agent

The run script gives your arguments to the JVM before `-jar`. Thus you can add the debug agent directly:

```bash
./distribution/scripts/run.sh -agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=5005
```

### Connect from an IDE

The debug agent listens on `localhost:5005`. We checked the procedures below against
IntelliJ IDEA 2026.2, Eclipse 4.38 and VS Code 1.142 with the Extension Pack for Java.

**IntelliJ IDEA:**
1. Select Run → Edit Configurations.
2. Click **+** (Add New Configuration) and select **Remote JVM Debug**.
3. Make sure that Host is `localhost` and Port is `5005`. These are the default values.
4. Click Apply.
5. Select the configuration and click Debug.

Source: https://www.jetbrains.com/help/idea/tutorial-remote-debug.html

**Eclipse:**
1. Select Run → Debug Configurations.
2. Select **Remote Java Application** and click **New**.
3. On the Connect tab, set Connection Type to **Standard (Socket Attach)**.
4. Set Host to `localhost`.
5. Set Port to `5005`.
6. Click Debug.

Source: https://help.eclipse.org/latest/topic/org.eclipse.jdt.doc.user/tasks/task-remotejava_launch_config.htm

**VS Code:** add this configuration to the `configurations` array in
`.vscode/launch.json`:
```json
{
    "type": "java",
    "name": "Attach to OSGi",
    "request": "attach",
    "hostName": "localhost",
    "port": 5005
}
```

Source: https://github.com/microsoft/vscode-java-debug/blob/main/Configuration.md

## IDE integration

### Eclipse PDE

We recommend Eclipse PDE for OSGi work. Checked against Eclipse 4.38 with m2e and the
m2e PDE connector ("PDE integration for Maven Tycho project packagings").

1. Import the projects:
   1. Select File → Import → Maven → Existing Maven Projects.
   2. Select the repository root.
   3. Import all projects.

   Do not use File → Import → Existing Projects into Workspace. Some bundles have no
   `.project` file, for example `com.kk.pde.ds.chatbot` and `com.kk.pde.ds.rag`. That
   wizard does not find these bundles. The Maven import makes the `.project` files.
2. Set the target platform:
   1. Open `com.kk.pde.ds.target/com.kk.pde.ds.target.target` in the Target Editor.
   2. Wait until Eclipse resolves the target. The target uses Maven locations. The m2e
      PDE target support resolves them.
   3. Click **Set as Active Target Platform** at the top right of the editor.
3. Create a run configuration:
   1. Select Run → Run Configurations → OSGi Framework → New.
   2. On the Bundles tab, select the bundles to include.
   3. On the Arguments tab, set Program arguments to `-console -consoleLog`.
   4. On the Arguments tab, set VM arguments to
      `-Dlogback.configurationFile=${project_loc:distribution}/configuration/logback.xml`.
      The `${project_loc:distribution}` variable gives the absolute path of the
      `distribution` project. Thus the working directory has no effect on the path.
4. To debug, use Debug on the run configuration. As an alternative, add the remote debug agent and attach.

### IntelliJ IDEA

We recommend this procedure: run the built product and attach the remote debugger.
Checked against IntelliJ IDEA 2026.2.

1. Build the product:
   ```bash
   ./mvnw clean verify
   ```
2. Start the product with the debug agent:
   ```bash
   ./distribution/scripts/run.sh -agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=5005
   ```
   Make sure that the console shows `Listening for transport dt_socket at address: 5005`.
3. Create a Remote JVM Debug configuration. Refer to [Connect from an IDE](#connect-from-an-ide).
4. Debug the configuration. IntelliJ IDEA connects to `localhost:5005`.

**Alternative: direct start**

1. Select Run → Edit Configurations, click **+** and select **JAR Application**.
2. Set Path to JAR to the absolute path of `<platform dir>/plugins/org.eclipse.osgi_<version>.jar`.
   Path to JAR needs the absolute path of one file. Thus do not use `*`. Use the real file name, for example
   `org.eclipse.osgi_3.23.0.v20250228-0640.jar`.
3. Set Program arguments to `-configuration configuration -console -consoleLog`.
4. Set Working directory to the platform directory of the product.

You do not have to set `-Dlogback.configurationFile`. The product `config.ini` sets
`logback.configurationFile=configuration/logback.xml`.

Source: https://www.jetbrains.com/help/idea/run-debug-configuration-jar.html

The platform directory is one of these, under `distribution/target/products/com.kk.pde.ds.product/`:

- `win32/win32/x86_64`
- `macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse`

### VS Code

Checked against VS Code 1.142 and https://code.visualstudio.com/docs/java/java-debugging.

1. Install the Extension Pack for Java.
2. Open the repository folder.
3. Build with the Maven Wrapper: `./mvnw clean verify`.
4. Start the product with the debug agent. Refer to [Use the run script with the debug agent](#use-the-run-script-with-the-debug-agent).
5. Attach the debugger with the `launch.json` configuration from [Connect from an IDE](#connect-from-an-ide).

## OSGi console commands

The `-console -consoleLog` flags give you the Gogo shell at the `g!` prompt. The Terminal page of the WebConsole has its own prompt, `osgi> ` by default.

### Bundle commands

| Command | Description |
|---------|-------------|
| `lb` | List the bundles with IDs and states |
| `lb -s` | List the bundles with their symbolic names |
| `lb <text>` | List only the bundles whose name contains the text, for example `lb fileinstall` |
| `ss` | List the bundles in the short Equinox format |
| `diag <id>` | Show why a bundle does not resolve |
| `start <id>` | Start a bundle |
| `stop <id>` | Stop a bundle |
| `refresh <id>` | Refresh a bundle |
| `update <id>` | Update a bundle |
| `uninstall <id>` | Uninstall a bundle |
| `headers <id>` | Show the bundle headers (`MANIFEST.MF`) |

### Service commands

| Command | Description |
|---------|-------------|
| `services` | List all registered services |
| `services <filter>` | Filter the services with an LDAP filter |

### DS (SCR) commands

| Command | Description |
|---------|-------------|
| `scr:list` | List all DS components |
| `scr:info <component>` | Show the component details |
| `scr:enable <component>` | Enable a component |
| `scr:disable <component>` | Disable a component |

### Example session

The bundle IDs change with the bundle set. Use the IDs that `lb` shows.

```
g! lb
g! scr:list
g! scr:info com.kk.pde.ds.app.App
g! services "(objectClass=com.kk.pde.ds.api.IGreet)"
g! stop <id of com.kk.pde.ds.app>     # App.stop() closes the Clock and Chat windows
g! start <id of com.kk.pde.ds.app>    # App.start() opens them again
g! exit                               # then type y
```

## Related documents

- [build.md](build.md): build the product.
- [troubleshooting.md](troubleshooting.md): symptoms, causes and fixes.
- [webconsole-and-health-checks.md](webconsole-and-health-checks.md): the WebConsole and the health checks.
- [webconsole-terminal.md](webconsole-terminal.md): the Terminal page of the WebConsole.
- [ecf-remote-services.md](ecf-remote-services.md): the two-JVM ECF demo.
- [rag-reference.md](rag-reference.md): Document Q&A configuration.
- [../SECURITY.md](../SECURITY.md): the HTTP surface on port 8080 has no authentication and listens on all network interfaces.
