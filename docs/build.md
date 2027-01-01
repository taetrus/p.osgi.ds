# Build Reference

This document tells you how the Maven Tycho build works and what it makes. It also describes the project layout, the target platform and the product definition.

Contents:

- [Requirements](#requirements)
- [Build commands](#build-commands)
- [Continuous integration](#continuous-integration)
- [Build outputs](#build-outputs)
- [Parent POM](#parent-pom)
- [Target platform](#target-platform)
- [Product definition](#product-definition)
- [Project structure](#project-structure)
- [File reference](#file-reference)
- [Statistics](#statistics)

Related documents:

- [running.md](running.md): how to run the products.
- [fat-jar.md](fat-jar.md): the single-JAR delivery model.
- [sbom.md](sbom.md): the SBOM of each product (profile `sbom`).
- [sbom-closed-network.md](sbom-closed-network.md): the SBOMs on a network with no internet connection.
- [sbom-gitlab.md](sbom-gitlab.md): an example pipeline for the SBOMs in GitLab.
- [testing.md](testing.md): the two test tiers and how to run them.
- [architecture.md](architecture.md): component and service wiring.
- [../README.md](../README.md): project overview.
- [../SECURITY.md](../SECURITY.md): known exposures of the localhost HTTP surface.

---

## Requirements

| Requirement | Version |
|-------------|---------|
| **JDK to build** | 21 or newer. Tycho 5 runs on Java 21, and the tier-2 test runtime needs `JavaSE-17`. CI uses Temurin 21. |
| **Java to run** | 8 or newer for the main product, 17 or newer for the ECF and spike products. All shipped bundles and the fat JAR launcher use Java 8 bytecode. |
| **Maven** | Use the Maven Wrapper: `./mvnw`. On Windows, use `mvnw.cmd` in `cmd.exe` or `.\mvnw.cmd` in PowerShell. On Maven 3.10, the build of this repository stops at once, and the error names the wrapper. The wrapper pins Maven 3.9.16, the version that CI uses. The wrapper reads the version from `.mvn/wrapper/maven-wrapper.properties`. Refer to [troubleshooting.md](troubleshooting.md#maven-310-cannot-build-this-repository). |
| **Node** (optional) | CI uses Node 22. It is necessary only for the tests of the [Terminal page script](webconsole-terminal.md#tests-of-the-line-editor-and-the-settings) and of the [SBOM page script](sbom.md#tests-and-ci). The Maven build does not use it. |
| **Internet** | Maven must download the target platform dependencies. Only the profile `sbom` also reads from `download.eclipse.org`. |

> **Local JDK note:** Homebrew `mvn` can use a different JDK than `java -version` shows. To use the same JDK as CI on macOS, set `JAVA_HOME=$(/usr/libexec/java_home -v 21)`.

---

## Build commands

Run all commands from the repository root. On Windows, use `mvnw.cmd` in `cmd.exe` or `.\mvnw.cmd` in PowerShell instead of `./mvnw`.

```bash
# Full build with tests and verification (what CI runs)
./mvnw clean verify

# Quick build (no tests)
./mvnw clean package -DskipTests

# Build specific modules: always list the target module and the OSGi upstream modules
./mvnw clean package -pl com.kk.pde.ds.target,com.kk.pde.ds.api

# Resume a failed build from the distribution module.
# Maven finds the earlier modules in the local repository only, so run
# "./mvnw clean install -DskipTests" one time before.
./mvnw verify -rf :distribution

# Quick build that also makes the raw SBOM of each product (docs/sbom.md)
./mvnw clean package -DskipTests -Psbom

# Build with debug output
./mvnw clean verify -X
```

Do not use `-pl <module> -am`. Maven cannot see the OSGi manifest dependencies. Thus `-am` builds only the parent, and the build fails with `requires osgi.bundle ... but it could not be found`.

For the test commands, see [testing.md](testing.md).

---

## Continuous integration

Maven Tycho builds this Eclipse PDE / OSGi DS project without an IDE. Tycho resolves the target platform from Maven Central. Then it makes a p2 repository and runnable products for each platform.

GitHub Actions runs the workflow on each push to `main` and on each pull request to `main`. The workflow is [.github/workflows/build.yml](../.github/workflows/build.yml). It has seven jobs. Six of them run for a pull request and for a push. The job `dependency-submission` runs only for a push to `main`. The project targets Windows and macOS, so the `build` job runs on macOS. The label is `macos-26-intel`, an x86_64 runner, and the macOS product is also for x86_64. Do not use `macos-latest`, an arm64 runner: on 2026-12-29, GitHub had no free arm64 runner for 4 of 9 runs. GitHub then cancels the job after 15 minutes. The job has these steps:

1. Set up JDK 21 (Temurin) with `actions/setup-java@v6` and `cache: maven`. This step restores two caches: the Maven repository (`~/.m2/repository`) and the Maven distribution of the wrapper (`~/.m2/wrapper/dists`). The other jobs with a Maven build use the same step. Refer to [The Maven caches](#the-maven-caches).
2. Run `./mvnw --batch-mode --no-transfer-progress clean verify`.
3. Run `./mvnw --batch-mode --no-transfer-progress -f fatjar clean package`. This step builds the [fat JAR](fat-jar.md) from the product of step 2 and runs the tests of its launcher.
4. Run `./mvnw --batch-mode --no-transfer-progress -f tools/pde2tycho verify`. This step tests the PDE-to-Tycho migration tool, which is outside the Tycho reactor.
5. Run `./mvnw --batch-mode --no-transfer-progress -f tools/sbom verify`. This step tests the [SBOM tool](sbom.md), which is also outside the Tycho reactor.
6. Run `bash distribution/scripts_test/run_sh_test.sh`. This step tests the [console log file](running.md#console-log-file) of `run.sh`, and the launcher and the 4 scripts of the ECF and spike products. It also tests that each shell script stops on a system that is not macOS.
7. Set up Node 22 with `actions/setup-node@v7`. Then run `node --test com.kk.pde.ds.webconsole.terminal/res_test/terminal-logic.test.js`. This step tests the [line editor and the settings rules of the Terminal page](webconsole-terminal.md#tests-of-the-line-editor-and-the-settings). The Maven build does not run these tests.
8. Run `node --test tools/sbom/src/test/js/sbom-page.test.js`. This step tests the script of the [SBOM page](sbom.md#view-the-sboms). The Maven build does not run these tests.

The `pde2tycho-windows` job runs the pde2tycho tests on `windows-latest` with `.\mvnw.cmd`. pde2tycho reads Windows paths and generates Windows run scripts, so its tests must also pass on Windows.

The `sbom` job runs on `windows-latest`. It runs the tests of the SBOM tool, builds the products with the profile `sbom`, and finishes the SBOM of each product. It fails if the number of SBOMs is not five, or if an SBOM contains a local path. It also fails if a bundle or a browser file needs a [new review](sbom.md#when-finish-asks-for-a-new-review). Then it [scans the SBOMs](sbom.md#scan-the-sboms) for known faults with `osv-scanner` in offline mode. A known fault that is not an [accepted fault](sbom.md#accept-a-known-fault) gives only a warning. Each other problem of the scan fails the job. A second scan without the accepted faults shows that the scan really finds faults. The scanner and the fault data come from the [import kit](sbom-closed-network.md), which the job makes and examines. Then the script `.github/verify-windows/closed-network.ps1` blocks the network, and makes and scans the SBOMs with the commands of the [example pipeline for GitLab](sbom-gitlab.md). The job also builds and tests the [small product from a folder](sbom.md#the-small-test-product). It uploads the SBOMs as the artifact `sbom` and the scan report with the [SBOM page](sbom.md#view-the-sboms) as the artifact `known-faults`. Refer to [sbom.md](sbom.md#tests-and-ci).

The `dependency-submission` job runs on `ubuntu-latest` after the `sbom` job, and only for a push to `main`. It sends the libraries of the five products to the dependency graph of GitHub, for the [Dependabot alerts](sbom.md#dependabot-alerts-for-the-libraries). The `sbom` job makes the file for it, the artifact `dependency-snapshot`. The workflow gives each job only the permission to read the repository. Only the `dependency-submission` job can write, and it runs no code of the repository.

The `windows-docs-phase` job runs the Windows commands of the docs on `windows-latest`. It runs each command exactly as the doc shows it, in `cmd.exe`, Windows PowerShell 5.1 and PowerShell 7. The job has 24 checks:

- The full build with `.\mvnw.cmd` and `mvnw.cmd`, the fat JAR with the tests of its launcher, and a build without tests.
- The single-test commands of [testing.md](testing.md), in each shell.
- A start of the product with `run.bat`, an HTTP request to `/api/greet` and a PowerShell call to the MCP server.
- With the same product, the terminal commands of [webconsole-terminal.md](webconsole-terminal.md#check-the-terminal-on-windows), in each PowerShell. They send `exec` without and with the token, read the stream and look for `echo äöü` output.
- The console log file of `run.bat`: the file of the running product, and `distribution/scripts_test/run_bat_test.ps1` with a fake `java.exe`. This test script also tests the launcher and the 4 scripts of the ECF and spike products. The charset of the Logback lines in the file. These three checks are not commands of the docs.
- A pde2tycho scan with `pde2tycho.bat`, and a build that continues from `distribution`.

The harness script `.github/verify-windows/verify.ps1` finds each command by the text of its line in the doc. If you change such a line, change the anchor in the script too.
If an anchor finds no line, or more than one line, the check fails. If one check fails, the job fails. The job summary shows a table of all results.

The job is a matrix of the four phases of `verify.ps1`. Each phase has its own Windows runner, and the phases run at the same time:

| Phase | Checks | Content |
|-------|--------|---------|
| `ps-build` | 4 | The full build in two shells, the fat JAR with the tests of its launcher, the build without tests |
| `tests` | 7 | The single-test commands |
| `runtime` | 11 | The product start, the MCP call, the terminal commands, the console log file, the pde2tycho scan |
| `resume` | 2 | The install and the build that continues from `distribution` |

The `runtime` phase first builds the product with the quick build, `clean package -DskipTests`. No phase uses files of a different phase. When you add a check to a phase, also change the number `expected` of that phase in the workflow. Each phase uploads its logs with `actions/upload-artifact@v7` as the artifact `windows-docs-logs-<phase>`.

The `windows-docs` job runs after the four phases. It passes only when all phases passed. The branch protection rule requires this job and not the phases. The job has `if: always()`. Without it, a failed phase skips the job, and GitHub counts a skipped required check as passed.

A new push to a pull request cancels the older run of the same pull request (`concurrency` in the workflow). A run on `main` is never canceled this way.

The `docs` job runs on `ubuntu-latest`. It runs [tools/doccheck/check-docs.sh](../tools/doccheck/check-docs.sh). The script does two checks:

1. It runs `ste-lint.py` on `README.md`, `CLAUDE.md`, `SECURITY.md`, `docs/*.md` and `docs/agents/*.md`. It also reads `GLOSSARY*.md`, `docs/adr/*.md` and `.out-of-scope/*.md` when they exist. A hard ASD-STE100 violation fails the job. An advisory finding, such as passive voice, does not fail it.
2. It runs `check_links.py` on the same files and on `docs/superpowers/`. A relative link to a missing file or to a missing heading anchor fails the job.

`ste-lint.py` is a copy of the linter of the `asd-ste100` skill, under the MIT license (`tools/doccheck/LICENSE-ste-lint`). Run the script locally before you push a doc change.

The workflow uses the wrapper and not the system `mvn` of the runner. The reason is the Maven 3.10 problem in [Requirements](#requirements).

A branch protection rule on `main` makes 4 of the 7 jobs required. A pull request can merge only when `build`, `docs`, `pde2tycho-windows` and `windows-docs` pass. The job `sbom` is not required, because a fault of the Eclipse server or of the server with the fault data must not block a merge. The job `dependency-submission` is not required, because it does not run for a pull request. The rule needs no review. It blocks force pushes to `main` and the deletion of `main`. It also applies to repository admins. If you rename a job, also change the rule. Otherwise GitHub waits for a check with the old name, and no pull request can merge.

### The Maven caches

The wrapper downloads Maven 3.9.16 from Maven Central when `~/.m2/wrapper/dists` does not contain it. With the cache, a job does not download it again. Thus a short Maven Central outage does not stop the job before Maven starts. The cache key is a hash of `.mvn/wrapper/maven-wrapper.properties`. When you change the Maven version in that file, the next run downloads the new version one time.

The cache of the Maven repository has a different key for each operating system. The key is a hash of the files in `MAVEN_CACHE_KEY_FILES` of the workflow: each `pom.xml` file, the `.target` file and the properties file of the wrapper. When one of these files changes, the next run downloads the libraries one time.

GitHub never changes a saved cache. The first job that saves a key decides the content for all jobs with this key. Thus only one job saves each cache of the Maven repository:

| Cache | Job that saves it | Jobs that only read it |
|-------|-------------------|------------------------|
| macOS | `build` | None |
| Windows | `windows-docs (ps-build)`, because it does the full build | The other `windows-docs` phases and `sbom` |
| Windows, pde2tycho | `pde2tycho-windows` | None |

The phase `resume` must not save the cache. It runs `mvnw clean install`, which writes our own bundles into the Maven repository. A later run could then use these old bundles.

When you add a Windows job with a Maven build, set `cache-read-only: true`, or give the job its own key with `cache-dependency-path`.

---

## Build outputs

| Output | Location |
|--------|----------|
| **p2 repository** | `distribution/target/repository/` |
| **Windows archive** | `distribution/target/products/com.kk.pde.ds.product-win32.win32.x86_64.zip` |
| **macOS archive** | `distribution/target/products/com.kk.pde.ds.product-macosx.cocoa.x86_64.tar.gz` |
| **SBOM of each product** | `distribution/target/sbom/<product>.cdx.json`, only after the procedure in [sbom.md](sbom.md#make-the-sboms) |
| **SBOM page** | `distribution/target/sbom-page.html`, only after the procedure in [sbom.md](sbom.md#view-the-sboms) |

Each archive contains all that the application needs. Unpack it on the target machine. Then run the launcher script in it, or run this command:

```bash
java -jar plugins/org.eclipse.osgi_*.jar -configuration configuration -console -consoleLog
```

On macOS, the product is in an `.app` bundle. Run the command from `Eclipse.app/Contents/Eclipse`.

The `run.sh` script in the macOS archive has mode 755. You do not have to make it executable.

Only the main product has archives. The ECF and spike products stay as materialized directories under `distribution/target/products/`. Their run scripts start them from there. For the run procedures, see [running.md](running.md).

The fat JAR is a separate build. See [fat-jar.md](fat-jar.md).

---

## Parent POM

**File**: `pom.xml`

```xml
<properties>
    <tycho.version>5.0.4</tycho.version>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    <maven.compiler.source>1.8</maven.compiler.source>
    <maven.compiler.target>1.8</maven.compiler.target>
</properties>
```

The parent POM has 21 modules. It also sets the versions of the test libraries (JUnit 5.14.5, Mockito 5.25.0, ByteBuddy 1.18.17). The test libraries are test-scope dependencies only.

### Build plugins

| Plugin | Purpose |
|--------|---------|
| `tycho-maven-plugin` | Enables OSGi/PDE build support |
| `target-platform-configuration` | Configures the target platform and the build environments |
| `tycho-compiler-plugin` | Compiles Java 8 bytecode |
| `maven-enforcer-plugin` (3.8.0) | Stops the build on Maven 3.10 or later ([reason](troubleshooting.md#maven-310-cannot-build-this-repository)) |
| `maven-surefire-plugin` (3.7.0) | Runs tier-1 tests (`*Test`) in a plain JVM |
| `tycho-surefire-plugin` | Runs tier-2 tests (`*IT`) inside Equinox (`plugin-test`) |
| `tycho-p2-director-plugin` | Materializes the products (no archives). In `distribution/pom.xml` |
| `maven-antrun-plugin` (3.2.0) | Post-processes the products and makes the main product archives. In `distribution/pom.xml` |

The `maven-antrun-plugin` step runs in the `package` phase, after the products exist. Thus the quick build (`clean package -DskipTests`) also makes complete products. The step does these tasks:

1. It changes the bundle paths in each `config.ini` from `reference:file:` to `reference:file:../plugins/`. This lets `java -jar` start the product.
2. It copies `settings/mcp.json`, `logback.xml`, the health check `*.config` files and `run.sh`/`run.bat` into the main product. On macOS, `settings/` is in `Eclipse.app/Contents/Eclipse`, next to `run.sh`. The Windows product also gets `console-charset.bat` and `console-tee.ps1`.
3. It copies `logback.xml`, the related run script and the launcher (`launch-product.sh` or `launch-product.bat`) into the ECF and spike products. Their Windows products also get `console-charset.bat`. The Ant `macrodef` `product-files` does the copies that all 5 products need. The `macrodef` `launched-product-files` adds the launcher.
4. It sets mode 755 on the `run*.sh` scripts. `launch-product.sh` does not need it, because the run scripts load that file.
5. It makes the two main product archives, with the changed `config.ini`. The macOS archive keeps mode 755 on `run.sh`.

### Build environments

```xml
<environments>
    <environment>
        <os>win32</os><ws>win32</ws><arch>x86_64</arch>
    </environment>
    <environment>
        <os>macosx</os><ws>cocoa</ws><arch>x86_64</arch>
    </environment>
</environments>
```

---

## Target platform

**File**: `com.kk.pde.ds.target/com.kk.pde.ds.target.target`

The target platform defines all OSGi bundles that are available to the build and the runtime. It has only Maven locations, with no p2 repository URLs. It lists each bundle explicitly, because Maven cannot see OSGi `Require-Bundle` and `Import-Package` requirements. The tables below show each group. The `.target` file is the source of truth.

#### OSGi core and runtime

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.eclipse.osgi` | 3.23.0 | OSGi framework (Equinox) |
| `org.eclipse.equinox.console` | 1.4.800 | Console support |
| `org.apache.felix.scr` | 2.2.12 | Declarative Services runtime |

#### Felix Gogo shell

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.apache.felix.gogo.runtime` | 1.1.6 | Shell runtime |
| `org.apache.felix.gogo.command` | 1.1.2 | Shell commands |
| `org.apache.felix.gogo.shell` | 1.1.4 | Interactive shell |

#### HTTP service

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.apache.felix.http.jetty` | 4.2.32 | Embedded Jetty server (Jetty 9.4.58) |
| `org.apache.felix.http.servlet-api` | 1.2.0 | Servlet API |

#### WebConsole

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.apache.felix.webconsole` | 4.3.16 | Web-based administration. Version 4.9.10 failed here, because it registers its login check before its security tracker exists. See [Library faults that stay](#library-faults-that-stay) |
| `org.apache.felix.webconsole.plugins.ds` | 2.1.0 | DS component viewer |
| `org.apache.felix.inventory` | 1.1.0 | Inventory support |
| `org.owasp.encoder:encoder` | 1.2.3 | HTML encoding. The health check WebConsole plugin 2.1.0 needs it. |

#### Configuration

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.apache.felix.configadmin` | 1.9.26 | Configuration Admin |
| `org.apache.felix.metatype` | 1.2.4 | Metatype service |
| `org.apache.felix.fileinstall` | 3.7.4 | Loads configurations automatically |

#### Health checks

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.apache.felix.healthcheck.api` | 2.0.4 | Health Check API |
| `org.apache.felix.healthcheck.core` | 2.0.8 | Core implementation |
| `org.apache.felix.healthcheck.generalchecks` | 2.0.6 | Built-in check types |
| `org.apache.felix.healthcheck.webconsoleplugin` | 2.1.0 | WebConsole integration |

#### Events

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.osgi.service.event` | 1.4.1 | Event API |
| `org.apache.felix.eventadmin` | 1.6.4 | Event Admin implementation |

#### OSGi services

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.osgi.service.component` | 1.5.1 | DS service interfaces |
| `org.osgi.service.component.annotations` | 1.5.1 | DS annotations |
| `org.osgi.util.function` | 1.2.0 | Functional interfaces |
| `org.osgi.util.promise` | 1.3.0 | Promise API |

#### Logging

| Bundle | Version | Purpose |
|--------|---------|---------|
| `ch.qos.logback:logback-classic` | 1.2.13 | Logging. This location includes the transitive dependencies. |

#### Utilities

| Bundle | Version | Purpose |
|--------|---------|---------|
| `commons-fileupload` | 1.6.0 | File upload support |
| `commons-io` | 2.16.1 | IO utilities |

#### Document parsing (RAG)

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.apache.pdfbox:pdfbox` | 2.0.37 | PDF text extraction and rasterization |
| `org.apache.pdfbox:fontbox` | 2.0.37 | Font support for PDFBox |
| `commons-logging` | 1.3.5 | Logging backend for PDFBox (JCL, not slf4j) |

#### ECF remote services (3.14.x line)

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.eclipse.ecf` | 3.10.0 | ECF core |
| `org.eclipse.ecf.identity` | 3.9.402 | Identity namespaces |
| `org.eclipse.ecf.remoteservice` | 8.14.0 | Remote service API |
| `org.eclipse.ecf.remoteservice.asyncproxy` | 2.1.200 | Asynchronous proxies |
| `org.eclipse.ecf.discovery` | 5.1.1 | Discovery API |
| `org.eclipse.ecf.sharedobject` | 2.6.200 | Generic provider transport |
| `org.eclipse.ecf.provider` | 4.9.1 | Generic provider |
| `org.eclipse.ecf.provider.remoteservice` | 4.6.1 | Generic remote service provider |
| `org.eclipse.ecf.osgi.services.remoteserviceadmin` | 4.9.1 | Remote Service Admin (RSA) |
| `org.eclipse.ecf.osgi.services.remoteserviceadmin.proxy` | 1.0.101 | RSA proxies |
| `org.eclipse.ecf.osgi.services.distribution` | 2.1.600 | Topology manager |
| `org.osgi.service.remoteserviceadmin` | 1.1.0 | OSGi RSA API |
| `org.eclipse.equinox.common` | 3.20.100 | Required by ECF |
| `org.eclipse.equinox.registry` | 3.12.400 | Required by ECF |
| `org.eclipse.equinox.concurrent` | 1.3.300 | Required by ECF |
| `org.eclipse.core.jobs` | 3.15.600 | Required by ECF |

#### Test harness (tier-2 tests only, never shipped)

| Bundle | Version | Purpose |
|--------|---------|---------|
| `org.eclipse.core.runtime` | 3.33.0 | Runtime for `tycho-surefire`, with its transitive closure |
| `org.eclipse.equinox.launcher` | 1.6.1000 | Starts the tier-2 test runtime |

The test libraries (JUnit, Mockito, ByteBuddy) are not in the target platform. They are test-scope dependencies in the poms.

#### Library faults that stay

Some libraries in the products contain known faults that stay. The usual cause is that only a newer major line has the fix, or that the fixed version did not work here. The file [`distribution/sbom/accepted-faults.toml`](../distribution/sbom/accepted-faults.toml) lists each of these faults, with a reason and a review date. Refer to [Accept a known fault](sbom.md#accept-a-known-fault).

The reasons apply to a demo that runs on a trusted computer. [SECURITY.md](../SECURITY.md) tells what to do before other people can connect.

#### Dependabot

[.github/dependabot.yml](../.github/dependabot.yml) makes GitHub open a pull request each week for new versions of the GitHub Actions and of the Maven poms (root, `fatjar`, `tools/pde2tycho`, `tools/sbom`). It does not read `tools/sbom/folder-product`, because the versions there are test data. When you update Tycho, change the version there by hand.
It opens no pull request for a new major version. Do a major update by hand, after a plan. On 2026-12-17, after this rule, Dependabot closed its major-version pull requests for `actions/checkout` and `actions/upload-artifact` (#56, #57). These two updates came by hand on 2026-12-30, to `actions/checkout@v7` and `actions/upload-artifact@v7`. GitHub showed a warning for the old versions, because they use Node 20. All actions of the workflow now use Node 24.
It also ignores the two versions in `.mvn/wrapper/maven-wrapper.properties`: Maven and the wrapper itself. For these updates, Dependabot starts Maven in a temporary folder without the bundles. Tycho then fails with `Manifest file not found`, and GitHub shows the run as failed. This occurred on 2026-12-24 (Maven 3.10.3) and on 2026-12-30 (wrapper 3.4.0). Update the wrapper by hand, and read [Maven 3.10 cannot build this repository](troubleshooting.md#maven-310-cannot-build-this-repository) first.
Dependabot also does not update the version of `check-jsonschema` in the workflow. This program contains the schema of GitLab for the [example pipeline](sbom-gitlab.md#tests).
Dependabot does not read the `.target` file. Thus it does not update the bundles of the target platform. Equinox is one of these bundles, also for the fat JAR, because `fatjar/pom.xml` has no version of it. The [scan of the SBOMs](sbom.md#scan-the-sboms) shows their known faults. The job `sbom` does this scan in each CI run. After each push to `main`, the job `dependency-submission` sends the libraries of the products to GitHub, so that Dependabot can also open [alerts](sbom.md#dependabot-alerts-for-the-libraries) for them. The automatic security updates of Dependabot must stay off, because it cannot change the `.target` file.

---

## Product definition

**File**: `distribution/p2.product`

The `distribution/` module also has four more product files: `com.kk.pde.ds.ecf.host.product`, `com.kk.pde.ds.ecf.consumer.product`, `com.kk.pde.ds.spike.master.product` and `com.kk.pde.ds.spike.detail.product`. This section describes the main product only.

### Product configuration

| Setting | Value |
|---------|-------|
| **UID** | `com.kk.pde.ds.product` |
| **Version** | `1.0.0.qualifier` |
| **Type** | bundles |
| **Include Launchers** | false (the product uses the Equinox launcher) |
| **Auto Include Requirements** | true |
| **config.ini** | `configuration/config.ini` for macOS and Windows |

### Launcher arguments

```xml
<launcherArgs>
    <programArgs>-consoleLog</programArgs>
    <vmArgs>-Declipse.ignoreApp=true -Dosgi.noShutdown=true
            -Dlogback.configurationFile=configuration/logback.xml</vmArgs>
    <vmArgsMac>-XstartOnFirstThread</vmArgsMac>
</launcherArgs>
```

### Bundle start levels

| Level | Bundles | Purpose |
|-------|---------|---------|
| **0** (default) | http.jetty, http.servlet-api, webconsole, webconsole.plugins.ds, inventory, osgi.service.servlet | HTTP infrastructure. Level 0 means "use the default start level". See the note below. |
| **1** | osgi, configadmin, metatype, webconsole.terminal | Core framework. The terminal bundle must start before the Gogo runtime (level 3). See [webconsole-terminal.md](webconsole-terminal.md#start-order). |
| **2** | scr, service.component, service.component.annotations, util.function, util.promise, fileinstall, service.event, eventadmin, healthcheck.api, healthcheck.core | Services |
| **3** | gogo.*, equinox.console, healthcheck.generalchecks, healthcheck.webconsoleplugin | Console and plugins |
| **4** | api, imp, app, rest, mcp.api, mcp.server, mcp.client, openrouter, mcp.llm, chatbot, rag | Application bundles (auto-start) |
| **4** | pdfbox, fontbox, commons-logging | RAG libraries (no auto-start) |

Notes on the start levels:

- In a product file, `startLevel="0"` means the default start level. `distribution/configuration/config.ini` sets `osgi.bundles.defaultStartLevel=4`. Thus the built `config.ini` starts the HTTP and WebConsole bundles at level 4 (`@4:start`).
- `org.eclipse.osgi` is the framework itself. Its level 1 entry has no effect.
- `org.osgi.service.servlet` has a start-level entry, but it is not in the plugin list and not in the built product.
- Tycho adds the requirements (Logback, slf4j) to the built `config.ini` at level 4 with no auto-start. commons-fileupload and commons-io have no `<configurations>` entry, so they also get level 4 with no auto-start.

The fat JAR uses the same `config.ini` and thus the same start levels. See [fat-jar.md](fat-jar.md#start-levels).

### Included plugins

`p2.product` lists the plugins below. Because `autoIncludeRequirements="true"`, Tycho also adds their requirements (for example Logback and slf4j) to the built product. Thus the `plugins/` directory contains more JARs than the list.

**Application (12)**:

- `com.kk.pde.ds.api`, `com.kk.pde.ds.imp`, `com.kk.pde.ds.app`, `com.kk.pde.ds.rest`
- `com.kk.pde.ds.mcp.api`, `com.kk.pde.ds.mcp.server`, `com.kk.pde.ds.mcp.client`, `com.kk.pde.ds.mcp.llm`
- `com.kk.pde.ds.openrouter`, `com.kk.pde.ds.chatbot`, `com.kk.pde.ds.rag`
- `com.kk.pde.ds.webconsole.terminal` (start level 1, see [webconsole-terminal.md](webconsole-terminal.md#start-order))

**RAG libraries**: `org.apache.pdfbox`, `org.apache.pdfbox.fontbox`, `org.apache.commons.commons-logging`

**Framework**:

- OSGi: `org.eclipse.osgi`, `org.eclipse.equinox.console`
- Felix: scr, gogo.*, http.*, webconsole.*, configadmin, metatype, fileinstall, eventadmin, healthcheck.*, inventory
- OSGi services: service.component, service.component.annotations, util.function, util.promise, service.event
- Apache Commons: commons-fileupload, commons-io

---

## Project structure

```
p.osgi.ds/
├── pom.xml                           # Parent POM (Tycho build, 21 modules)
├── mvnw, mvnw.cmd                    # Maven Wrapper (use these, not the system mvn)
├── .mvn/wrapper/                     # Wrapper config (pins Maven 3.9.16)
├── .github/workflows/build.yml       # CI: 7 jobs on Temurin 21 (see Continuous integration)
├── .github/dependency-snapshot.jq    # Converts the SBOMs of the products for the dependency graph of GitHub
├── .github/verify-windows/           # Harness of the windows-docs-phase job, and the closed-network test of the sbom job. One script only for macOS: gitlab-example-mistakes.ps1
├── .github/pull_request_template.md  # PR description, with the documentation checklist
├── CLAUDE.md                         # IDE guidance
├── README.md                         # Project overview
├── SECURITY.md                       # Known exposures of the localhost HTTP surface
├── docs/                             # Design notes, how-to guides, references
├── settings/
│   └── mcp.json                      # MCP client config (copied into the product, not read by the app)
│
├── com.kk.pde.ds.target/             # Target platform definition
│   ├── pom.xml
│   └── com.kk.pde.ds.target.target   # Maven dependencies for OSGi
│
├── com.kk.pde.ds.api/                # Service API bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   └── src/com/kk/pde/ds/api/
│       └── IGreet.java               # Service interface
│
├── com.kk.pde.ds.imp/                # Service implementation bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/                     # DS component descriptors
│   │   ├── com.kk.pde.ds.imp.Greet.xml
│   │   └── com.kk.pde.ds.imp.GreetHealthCheck.xml
│   ├── src/com/kk/pde/ds/imp/
│   │   ├── Greet.java                # IGreet implementation
│   │   └── GreetHealthCheck.java     # Custom health check
│   └── src_test/                     # GreetTest, GreetHealthCheckTest, GreetServiceIT
│
├── com.kk.pde.ds.app/                # Service consumer bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/
│   │   └── com.kk.pde.ds.app.App.xml
│   ├── src/com/kk/pde/ds/app/
│   │   └── App.java                  # Consumer component (opens Clock + Chat windows)
│   └── src_test/                     # AppTest
│
├── com.kk.pde.ds.rest/               # REST API bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/
│   │   └── com.kk.pde.ds.rest.GreetServlet.xml
│   ├── src/com/kk/pde/ds/rest/
│   │   ├── GreetServlet.java         # HTTP Whiteboard servlet
│   │   └── GreetResponse.java        # Response DTO
│   └── src_test/                     # GreetServletTest
│
├── com.kk.pde.ds.webconsole.terminal/ # Terminal page of the WebConsole (generic plugin)
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF          # Bundle-Activator: starts the output capture
│   ├── OSGI-INF/                     # DS descriptor of TerminalPlugin
│   ├── res/                          # Browser files (xterm.js 6.0.0 and add-ons, terminal-logic.js, terminal.js, CSS, licenses)
│   ├── res_test/                     # Node tests of terminal-logic.js (not shipped)
│   ├── src/com/kk/pde/ds/webconsole/terminal/
│   │   ├── Activator.java, TerminalRuntime.java  # Bundle start, shared parts
│   │   ├── StdCapture.java, LineAssembler.java   # Capture of System.out and System.err
│   │   ├── OutputHub.java, SseEncoder.java       # Ring buffer and event stream
│   │   ├── Shell.java                            # Gogo session and worker thread
│   │   ├── TerminalPlugin.java                   # WebConsole plugin (page, stream, exec)
│   │   └── TextSanitizer.java, Token.java        # Output cleaning and request token
│   └── src_test/                     # 10 *Test classes, ShellIT, TerminalPluginIT
│
├── com.kk.pde.ds.mcp.api/            # MCP tool API bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── src/com/kk/pde/ds/mcp/api/
│   │   ├── IMcpTool.java             # Tool contract interface
│   │   ├── ToolResult.java           # Text, failure mark and sources of one tool call
│   │   ├── IMcpToolRegistry.java     # Tool registry interface: list the tools, call a tool by name
│   │   ├── ToolInfo.java             # Name, description and input schema of a tool
│   │   ├── UnknownToolException.java # No registered tool has that name
│   │   └── Json.java                 # Shared hand-rolled JSON parser
│   └── src_test/                     # JsonTest
│
├── com.kk.pde.ds.mcp.server/         # MCP server bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/                     # DS component descriptors
│   ├── src/com/kk/pde/ds/mcp/server/
│   │   ├── McpServlet.java           # JSON-RPC 2.0 HTTP endpoint
│   │   ├── McpToolRegistry.java      # Dynamic tool registry
│   │   └── tools/
│   │       ├── EchoTool.java         # echo
│   │       ├── GreetTool.java        # greet (uses IGreet)
│   │       ├── SystemInfoTool.java   # system_info
│   │       ├── CalculatorTool.java   # calculator
│   │       ├── DateTimeTool.java     # date_time
│   │       ├── BundleListTool.java   # bundle_list
│   │       └── HttpFetchTool.java    # http_fetch
│   └── src_test/                     # McpServletTest, McpToolRegistryTest, 3 test classes for the tools
│
├── com.kk.pde.ds.mcp.client/         # MCP client bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/com.kk.pde.ds.mcp.client.McpClient.xml
│   ├── src/com/kk/pde/ds/mcp/client/
│   │   └── McpClient.java            # Protocol test client
│   └── src_test/                     # McpClientTest
│
├── com.kk.pde.ds.openrouter/         # Model endpoint module (plain classes, no DS component)
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── src/com/kk/pde/ds/openrouter/
│   │   ├── ModelEndpoint.java        # Settings, HTTP exchange, default chat model
│   │   ├── ModelEndpointException.java # A failure and its reason
│   │   └── SavedSettings.java        # settings/chatbot.properties
│   └── src_test/                     # 3 *Test classes and LocalModelEndpoint (a small server)
│
├── com.kk.pde.ds.mcp.llm/            # LLM bridge bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/
│   ├── src/com/kk/pde/ds/mcp/llm/
│   │   ├── Conversation.java         # The messages of a conversation, one turn at a time
│   │   ├── TurnResult.java           # An answer with its sources, or a failure with its cause
│   │   ├── OpenRouterAgent.java      # The steps of a turn, with tool calls
│   │   └── LlmChatServlet.java       # HTTP endpoint for LLM chat
│   └── src_test/                     # 3 *Test classes and LocalModelEndpoint (a small server)
│
├── com.kk.pde.ds.chatbot/            # Chatbot UI bundle
│   ├── pom.xml
│   ├── META-INF/MANIFEST.MF
│   ├── OSGI-INF/
│   ├── lib/                          # Embedded commonmark 0.21.0 (+ GFM tables)
│   ├── src/com/kk/pde/ds/chatbot/
│   │   ├── ChatService.java          # DS component (conversation, settings)
│   │   ├── ChatConfig.java           # The session model and the saved settings
│   │   ├── ChatFrame.java            # Main window (JFrame)
│   │   ├── ChatPanel.java            # Message display (styled)
│   │   ├── InputPanel.java           # Text input + buttons
│   │   ├── SettingsDialog.java       # API key / model / base URL editor
│   │   ├── ModelSelector.java        # The list of models in the window
│   │   ├── ModelFetcher.java         # Model list (tool-capable models only)
│   │   ├── MarkdownStyler.java       # Markdown rendering of replies
│   │   └── DarkTheme.java            # Swing dark theme
│   └── src_test/                     # 6 *Test classes
│
├── com.kk.pde.ds.rag/                # Document Q&A (RAG) bundle
│   ├── OSGI-INF/
│   ├── src/com/kk/pde/ds/rag/
│   │   ├── api/                      # DocumentParser, TextChunker, EmbeddingClient, VectorStore, SearchResult, OcrEngine, ...
│   │   ├── internal/                 # Implementations (PDFBox parser, chunker, embeddings, OCR, ...)
│   │   └── tool/                     # DocumentSearchTool, IngestDocumentsTool
│   └── src_test/                     # 8 *Test classes, Fakes and LocalModelEndpoint (a small server)
│
├── com.kk.pde.ds.ecf.api/            # IRemoteGreet contract
├── com.kk.pde.ds.ecf.host/           # RemoteGreetImpl, exported over ECF
├── com.kk.pde.ds.ecf.consumer/       # RemoteGreetConsumer, GreetCommand, EDEF file
│
├── com.kk.pde.ds.spike.api/          # Spike contract (DockLayout, ICatalogService, ...)
├── com.kk.pde.ds.spike.master/       # Spike master (MasterApp, CatalogServiceImpl) + src_test/
├── com.kk.pde.ds.spike.detail/       # Spike detail (DetailApp) + EDEF file + src_test/
│
├── com.kk.pde.ds.feature/            # Feature (bundle grouping)
│   ├── pom.xml
│   └── feature.xml
│
├── fatjar/                           # Fat JAR launcher (standalone, not in the reactor)
│   ├── pom.xml                       # Plain Maven (not Tycho)
│   ├── run.sh                        # Build + run convenience script
│   ├── src/assembly/fatjar.xml       # Assembly descriptor
│   ├── src/main/java/.../Main.java   # Unpacks and starts the product in the JAR
│   └── src/test/                     # Tests of the launcher with a small product
│
├── tools/pde2tycho/                  # PDE-to-Tycho migration CLI (plain Maven, not in the reactor)
├── tools/sbom/                       # SBOM tool: finishes, scans and shows the SBOM of a product (plain Maven, not in the reactor)
│   ├── src/test/js/                  # Node tests of the script of the SBOM page
│   ├── import-kit.ps1                # Makes the import kit for a closed network
│   ├── gitlab/                       # Example pipeline for GitLab with Windows runners, and its Maven settings
│   ├── scripts_test/                 # Tests of import-kit.ps1 (Windows PowerShell 5.1)
│   └── folder-product/               # Test product of the tool: all bundles come from one folder (separate build)
│
└── distribution/                     # Products and p2 repository
    ├── pom.xml
    ├── p2.product                    # Main product definition
    ├── com.kk.pde.ds.ecf.host.product
    ├── com.kk.pde.ds.ecf.consumer.product
    ├── com.kk.pde.ds.spike.master.product
    ├── com.kk.pde.ds.spike.detail.product
    ├── category.xml                  # p2 category structure
    ├── sbom/project.json             # Project configuration of the SBOM tool
    ├── sbom/library-identities.json  # Library identity file: which library a bundle is or contains
    ├── sbom/accepted-faults.toml     # Accepted faults file: the known faults that stay, with reasons
    ├── configuration/
    │   ├── config.ini                # OSGi framework config
    │   ├── logback.xml               # Logging configuration
    │   └── configs/                  # Health check configs
    │       └── *.config                 # 6 health check files
    ├── scripts_test/                 # Tests of the .sh and .bat files (not shipped)
    └── scripts/                      # 5 run scripts and their helpers
        ├── run.sh / run.bat                            # Main product
        ├── console-tee.ps1                             # Console log file on Windows
        ├── console-charset.bat                         # Code page of the console, for the .bat files
        ├── launch-product.sh / launch-product.bat      # Launcher of the 4 scripts below
        ├── run-ecf-host.sh / run-ecf-host.bat
        ├── run-ecf-consumer.sh / run-ecf-consumer.bat
        ├── run-spike-master.sh / run-spike-master.bat
        └── run-spike-detail.sh / run-spike-detail.bat
```

---

## File reference

The tables below give the purpose of the important files. The tree in [Project structure](#project-structure) shows where they are.

### Build configuration

| File | Purpose |
|------|---------|
| `pom.xml` | Parent Maven Tycho POM |
| `*/pom.xml` | Module-specific POMs |
| `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | Maven Wrapper (Maven 3.9.16) |
| `.github/workflows/build.yml` | CI workflow |
| `.github/dependency-snapshot.jq` | Converts the finished SBOMs to the snapshot that CI sends to GitHub. Refer to [sbom.md](sbom.md#dependabot-alerts-for-the-libraries). |
| `.github/verify-windows/verify.ps1`, `lib.ps1` | Harness of the `windows-docs-phase` job: the Windows commands of the docs and their anchors |
| `.github/verify-windows/closed-network.ps1` | Test of the `sbom` job: blocks the network and starts `gitlab-example.ps1`. It compares the Maven settings of the example with [sbom-closed-network.md](sbom-closed-network.md#the-first-import). |
| `.github/verify-windows/gitlab-example.ps1`, `GitLabPackages.java` | Runs the commands of the [example pipeline for GitLab](sbom-gitlab.md) as the GitLab Runner does, with a substitute for the package registry |
| `.github/verify-windows/gitlab-example-mistakes.ps1` | Shows that `gitlab-example.ps1` finds mistakes in the pipeline. CI does not run it. Refer to [sbom-gitlab.md](sbom-gitlab.md#tests). |
| `.github/pull_request_template.md` | PR description template, with the documentation checklist |
| `com.kk.pde.ds.target/*.target` | Target platform definition |

### Product configuration

| File | Purpose |
|------|---------|
| `distribution/p2.product` | Main product definition with bundles and start levels |
| `distribution/com.kk.pde.ds.{ecf.host,ecf.consumer,spike.master,spike.detail}.product` | ECF and spike product definitions |
| `distribution/category.xml` | p2 repository category structure |
| `distribution/sbom/project.json` | Project configuration of the SBOM tool: the prefix of our own bundles, the license and the locations of the two reviewed files below |
| `distribution/sbom/library-identities.json` | [Library identity file](sbom.md#the-library-identity-file): which public library a bundle is, or which hidden libraries it contains. Examine its entry when you change the version of a bundle. |
| `distribution/sbom/accepted-faults.toml` | [Accepted faults file](sbom.md#accept-a-known-fault): the known faults that stay, each with a reason and a review date. |
| `distribution/configuration/config.ini` | OSGi framework configuration |
| `distribution/configuration/logback.xml` | Logging configuration |
| `distribution/configuration/configs/*.config` | Health check configurations |

### Launcher scripts

| File | Purpose |
|------|---------|
| `distribution/scripts/run.sh` | macOS launcher for the main product |
| `distribution/scripts/run.bat` | Windows launcher for the main product |
| `distribution/scripts/console-tee.ps1` | Writes the console log file for `run.bat` |
| `distribution/scripts/console-charset.bat` | Finds the code page of the Windows console for `run.bat` and `launch-product.bat`. The build copies it into each Windows product. |
| `distribution/scripts/launch-product.{sh,bat}` | The launcher of the ECF and spike products, one file for each system. Refer to [running.md](running.md#scripts-of-the-ecf-and-spike-products). |
| `distribution/scripts/run-ecf-{host,consumer}.{sh,bat}` | Start the ECF host and consumer products through the launcher |
| `distribution/scripts/run-spike-{master,detail}.{sh,bat}` | Start the spike master and detail products through the launcher |
| `distribution/scripts_test/` | `run_sh_test.sh` and `run_bat_test.ps1`. They test the console log file, the launcher, the Java check, the console charset (Windows) and the system check (shell scripts). |

### Application sources

| File | Purpose |
|------|---------|
| `com.kk.pde.ds.api/src/.../IGreet.java` | Service interface |
| `com.kk.pde.ds.imp/src/.../Greet.java` | Service implementation |
| `com.kk.pde.ds.imp/src/.../GreetHealthCheck.java` | Custom health check |
| `com.kk.pde.ds.app/src/.../App.java` | Service consumer |
| `com.kk.pde.ds.rest/src/.../GreetServlet.java` | HTTP Whiteboard servlet |
| `com.kk.pde.ds.rest/src/.../GreetResponse.java` | Response DTO |

### OSGi metadata

| File | Purpose |
|------|---------|
| `*/META-INF/MANIFEST.MF` | Bundle metadata (exports, imports and more) |
| `*/OSGI-INF/*.xml` | DS component descriptors |
| `com.kk.pde.ds.feature/feature.xml` | Feature definition |

### Runtime settings

| File | Purpose |
|------|---------|
| `settings/mcp.json` | MCP client configuration. It points to `http://localhost:8080/mcp`. The application does not read it. |
| `<working dir>/settings/chatbot.properties` | Chatbot settings (API key, model, base URL). The Settings dialog writes this file. |

---

## Statistics

| Metric | Count |
|--------|-------|
| Maven modules | 21 in the root pom. The reactor has 22 projects with the parent. `fatjar`, `tools/pde2tycho` and `tools/sbom` build separately. |
| Application bundles | 18 (api, imp, app, rest, webconsole.terminal, mcp.api/server/client/llm, openrouter, chatbot, rag, ecf.api/host/consumer, spike.api/master/detail) |
| Tests | 411 in 50 classes across 13 bundles: 398 plain-JVM (`*Test`) and 13 in-framework (`*IT`). On macOS, one of them is skipped, because it needs a Windows file system. JUnit 5 and Mockito. |
| Tests of the fat JAR launcher | 15 in one class. They run with the build of the fat JAR and not in the reactor. |
| Tests of the SBOM tool | 245 in ten classes. They run with the build of the tool and not in the reactor. One more class has 4 tests for the [small product from a folder](sbom.md#the-small-test-product). They run only after the build of this product. |
| Tests of the import kit script | 25 in one file. The job `sbom` runs them in Windows PowerShell 5.1. The Maven build does not run them. |
| Tests of the terminal page script | 45 in one file. Test runner of Node. The Maven build does not run them. |
| Tests of the SBOM page script | 12 in one file. Test runner of Node. The Maven build does not run them. |
| DS components | 32 (`OSGI-INF/*.xml` descriptors) |
| MCP tools | 9 (echo, greet, system_info, calculator, date_time, bundle_list, http_fetch, document_search, ingest_documents) |
| Health checks | 7 (1 custom and 6 file-based) |
| Run scripts | 10 (`run`, `run-ecf-host/consumer`, `run-spike-master/detail`, each as `.sh` and `.bat`). The 8 ECF and spike scripts use 2 launchers (`launch-product.sh` and `launch-product.bat`). |
| Products | 5 (main, ecf.host, ecf.consumer, spike.master, spike.detail), each for Windows and macOS |
| Start levels | 5 (0 to 4) |
| Target dependencies | 49 Maven coordinates in the `.target` file |
