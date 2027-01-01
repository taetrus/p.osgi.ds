# SBOMs on a closed network

This document tells you how to make and scan the SBOMs on a closed network, which has no connection to the internet. You carry one folder into this network, the import kit. For all other files, the closed network needs only its internal Maven mirror.

Contents:

- [Overview](#overview)
- [Make the import kit](#make-the-import-kit)
- [The first import](#the-first-import)
- [The monthly update](#the-monthly-update)
- [The Maven mirror](#the-maven-mirror)
- [How the tool gets into the closed network](#how-the-tool-gets-into-the-closed-network)
- [Data about your bundles](#data-about-your-bundles)
- [A new version of the scanner or the generator](#a-new-version-of-the-scanner-or-the-generator)
- [Tests](#tests)

Related documents:

- [sbom.md](sbom.md): how to make and scan the SBOMs, and how to read the report.
- [sbom-gitlab.md](sbom-gitlab.md): an example pipeline for GitLab with Windows runners, which uses the import kit.
- [GLOSSARY.md](../GLOSSARY.md): the words of the SBOMs, for example fault data and import kit.

---

## Overview

```mermaid
flowchart LR
    I["Computer with internet<br/>import-kit.ps1"] -->|"import kit, 335 MB<br/>monthly update, 237 MB"| T["Transfer"]
    T --> C["import-kit.ps1 -Check"]
    subgraph closed ["Closed network"]
        C --> G["Generator"]
        C --> S["Scanner and fault data"]
        M["Maven mirror"] --> G
        G --> F["sbom finish"] --> S --> R["Report"]
    end
```

| File in the import kit | Content | Used by |
|------------------------|---------|---------|
| `osv-scanner.exe` | The scanner for Windows (64 MB). | `sbom scan`, `sbom view` |
| `osv-scalibr/Maven/all.zip`, `osv-scalibr/npm/all.zip` | The fault data for Maven (11 MB) and npm (226 MB). jQuery and xterm.js need the npm data. | `sbom scan`, `sbom view` |
| `fault-data-date.txt` | The date of the fault data. | `sbom scan`, `sbom view` |
| `generator/CBI-p2-SBOM-Products-Updates-<build>.zip` | The generator (33 MB). | The profile `sbom` |
| `spdx/licenses/licenses.json`, `spdx/licenses/exceptions.json` | The SPDX license list. | The generator |
| `checksums-tools.txt` | The SHA-256 of the scanner, the generator and the license list. | `import-kit.ps1 -Check` |
| `checksums-fault-data.txt` | The SHA-256 of the fault data and its date. | `import-kit.ps1 -Check` |

The sizes are from 2026-12-31.

---

## Make the import kit

You need a Windows computer with a connection to the internet, and a copy of this repository. The script needs only Windows PowerShell 5.1 and `curl.exe`. Both are a part of Windows.

1. Do this command from the repository root:

   ```powershell
   powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 import-kit
   ```

2. Make sure that the last line of the output is `Wrote` and the folder. If an error occurs, the last line starts with `import-kit:`, and the exit code is 1.

The script gives the folder its name only when all files are complete. After a failed download, there is no folder. The script does not change a folder that exists.

| Option | Effect |
|--------|--------|
| `-Update` | The folder contains only the fault data, its date and its checksums. Refer to [The monthly update](#the-monthly-update). |
| `-Check` | The script downloads nothing. It examines the files of the folder. |
| `-Pom <file>` | The pom with the profile `sbom`. The default is `distribution/pom.xml`. |

**The versions.** The script contains the version of the scanner and the checksum from its publisher. If the scanner has a different checksum, the script stops. The script reads the build of the generator from the profile `sbom`. Thus the kit always contains the same build that the profile uses.

---

## The first import

In these examples, the closed network uses the folder `C:\sbom` and the Maven mirror `https://nexus.example.org/repository/maven`. Replace them with your own values.

1. Copy the import kit to `C:\sbom\import-kit`.
2. Examine the kit. Do this command from the root of the repository in the closed network:

   ```powershell
   powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 C:\sbom\import-kit -Check
   ```

   If a file changed, is missing or is not complete, the exit code is 1 and the script names the file:

   ```text
   import-kit: do not use C:\sbom\import-kit:
     - osv-scalibr/npm/all.zip changed or is not complete
   ```

   In this case, copy the kit again.
3. Unpack the generator:

   ```powershell
   Expand-Archive (Get-Item C:\sbom\import-kit\generator\*.zip).FullName C:\sbom\generator
   ```

4. Write this content into the file `.m2\settings.xml` in your user folder. If the file exists, add the profile to it:

   ```xml
   <settings>
     <mirrors>
       <mirror>
         <id>internal</id>
         <mirrorOf>*</mirrorOf>
         <url>https://nexus.example.org/repository/maven</url>
       </mirror>
     </mirrors>
     <profiles>
       <profile>
         <id>closed-network</id>
         <properties>
           <sbom.generator.repository>file:/C:/sbom/generator/</sbom.generator.repository>
           <content-redirections>https://repo.maven.apache.org/maven2/->https://nexus.example.org/repository/maven/,https://repo1.maven.org/maven2/->https://nexus.example.org/repository/maven/,https://spdx.org/->file:/C:/sbom/import-kit/spdx/</content-redirections>
         </properties>
       </profile>
     </profiles>
     <activeProfiles>
       <activeProfile>closed-network</activeProfile>
     </activeProfiles>
   </settings>
   ```

5. Tell the Maven Wrapper the address of the mirror. It must not end with `/`:

   ```powershell
   $env:MVNW_REPOURL = 'https://nexus.example.org/repository/maven'
   ```

   Without this variable, the wrapper reads Maven from `repo.maven.apache.org` and fails. If you start an installed Maven, this step is not necessary.
6. Make and scan the SBOMs. Refer to [sbom.md](sbom.md#make-the-sboms). The commands are the same as on a computer with internet. For the option `--kit`, give `C:\sbom\import-kit`.

The [example pipeline for GitLab](sbom-gitlab.md) has the same settings in its own file, `tools/sbom/gitlab/settings.xml`. If you change one of the two, change the other one also.

The two properties in step 4 change the generator. The pom stays the same:

| Property | Effect |
|----------|--------|
| `sbom.generator.repository` | The location of the generator. The profile `sbom` reads this property. |
| `content-redirections` | A list of address pairs, with a comma between them and no space. The generator replaces the left address with the right one. Each address must end with `/`. |

The last pair takes the SPDX license list from the kit. An internal web server is also possible, for example `https://spdx.org/->https://files.example.org/spdx/`. Copy the folder `spdx` of the kit to this server.

---

## The monthly update

The fault data becomes old, because the public databases get new faults each day. If the data is more than 45 days old, the report of `scan` shows a warning. Import new fault data each month.

1. On the computer with internet, make the update:

   ```powershell
   powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 import-kit-update -Update
   ```

2. Copy the folder `import-kit-update` into the closed network.
3. Examine the update, copy it into the kit, and examine the full kit:

   ```powershell
   powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 import-kit-update -Update -Check
   Copy-Item import-kit-update\* C:\sbom\import-kit -Recurse -Force
   powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 C:\sbom\import-kit -Check
   ```

   If the first command gives an error, do not do the second one. Copy the update again.
4. Scan the SBOMs again, also the SBOMs of the old releases. A scan needs no build.

---

## The Maven mirror

Maven and the generator read from the mirror. The mirror must contain more than the files of a usual build. The generator compares each jar in the product with the public one. Thus it also reads a library that is only a file in one of our bundles.

An example is commonmark in the chatbot bundle. No Maven build asks for it. A mirror that has only the files of earlier builds does not contain it. In a test, the generator reported success with such a mirror, and `finish` stopped with the exit code 3:

```text
sbom: com.kk.pde.ds.product: these bundles have no library identity:
  - lib/commonmark-0.21.0.jar (plugins/com.kk.pde.ds.chatbot_1.0.0.jar^lib/commonmark-0.21.0.jar)
```

To correct this, add the jar and the pom of the library to the mirror. Then delete the cache of the generator, because it also keeps the answer "not found". The cache is the folder `.cache\tycho\.sbom` in the local Maven repository. Do not add an entry to the library identity file for this problem.

The mirror must permit access without a password. The generator has no option for a user name or a password.

---

## How the tool gets into the closed network

The import kit does not contain the SBOM tool. The tool is source code in `tools/sbom`, with the script `import-kit.ps1`. It goes the same way as your other source code. For a different project, refer to [Use in a different project](sbom.md#use-in-a-different-project).

`sbom.bat` builds the tool at its first start. For this, it uses the Maven Wrapper and the mirror. If the mirror does not have the necessary Maven plugins, build the tool on the computer with internet:

```powershell
.\mvnw.cmd -f tools/sbom package -DskipTests
```

Then copy the file `tools\sbom\target\sbom.jar` to the same location in the closed network. If this file exists, `sbom.bat` starts only Java 17 or later, and no Maven. This does not work on a GitLab runner, because the runner [deletes the file](sbom-gitlab.md#before-you-start) before each job.

---

## Data about your bundles

| Program | Requests |
|---------|----------|
| `import-kit.ps1` | It downloads the files of the kit. The requests contain no data about your bundles. |
| `sbom finish`, `sbom scan` and `sbom view` | No request. `scan` and `view` start the scanner with the option `--offline`. |
| The [SBOM page](sbom.md#view-the-sboms) | No request. Only a click on the link of a fault opens `osv.dev`. |
| The generator | It asks a Maven server for the jar and the pom of each bundle that has Maven details. |

**The generator tells the Maven server the names of internal bundles.**

It asks for each bundle that has Maven details, also if the bundle is from you or from a vendor. It does not ask for bundles with a `-SNAPSHOT` version. Our bundles have such a version, and in a test on 2026-12-31 the generator asked for none of them. After we changed their versions to `1.0.0`, it asked for all 18.

- On the closed network, the property `content-redirections` sends these requests to your mirror. Make sure that the mirror does not send them to a public server.
- On a computer with internet, the requests go to `repo.maven.apache.org`. To prevent this for your release versions, add a pair for your own group to `content-redirections`. The right address is an empty folder. In the same test, the generator then sent no request about our bundles, and the SBOM had the same number of libraries. This is an example for the group `com.example`:

  ```text
  https://repo.maven.apache.org/maven2/com/example/->file:/C:/sbom/none/
  ```

Never set the option `advisory` of the generator. It sends the names of all bundles to `api.osv.dev`.

---

## A new version of the scanner or the generator

1. Change the version:
   - **Scanner:** change the version and the checksum in `tools/sbom/import-kit.ps1`. The checksum is in the file `osv-scanner_SHA256SUMS` of the release. Change also the commands for macOS in [sbom.md](sbom.md#get-the-scanner-and-the-fault-data).
   - **Generator:** change the property `sbom.generator.repository` in `distribution/pom.xml`. In this repository, change it also in `tools/sbom/folder-product/product/pom.xml`.
2. Make a full import kit and import it. A monthly update does not contain the scanner and the generator.
3. If the generator changed, unpack it into an empty folder.

After this change, `-Check` finds an old kit. It reports that the scanner does not have the new version, or that the ZIP file of the new generator is missing.

---

## Tests

The CI job `sbom` makes the import kit with the script in Windows PowerShell 5.1. Then the script `.github/verify-windows/closed-network.ps1` does [the first import](#the-first-import) with the settings of this document:

1. It makes a new copy of the repository. The local Maven repository, the folder of the Maven Wrapper and the cache of the generator are empty.
2. It starts a local web server as the Maven mirror. The server has the files of the builds that the job did before.
3. It connects to five public servers with `java.exe` and with `curl.exe`. All 10 connections must be possible. If not, the test cannot prove the block and stops.
4. It blocks the outgoing connections in the Windows firewall and tries the 10 connections again. None of them must be possible. Only the programs that ran before the block keep their network, because the computer must stay connected to GitHub.
5. It makes and scans the SBOMs with the commands of the [example pipeline for GitLab](sbom-gitlab.md#tests). The Maven settings of the example are the settings of this document, with variables in place of the addresses. The test compares the two.
6. It compares the libraries of the main product with the SBOM that the job made with a network. It also examines the requests to the mirror and the files of the kit.

The results on 2027-01-01:

| Check | Result |
|-------|--------|
| Possible connections before the block | 10 of 10 |
| Possible connections with the block | 0 of 10 |
| Build and `finish` with the block | Exit code 0 |
| `scan` with the block and with no accepted faults file | Exit code 4, which is correct for a product with known faults |
| Libraries in the SBOM of the main product, without our own bundles | 87, with the same names and versions as with a network |
| Report of the scan of the main product | 21 known faults, 80 examined libraries and 7 libraries that are not checked, as with a network |
| Requests to the mirror | 1707. None of them contained the name of one of our bundles. |
| Import kit after the scan | No changed file and no new file |

On 2026-12-31, the scan on macOS with a blocked network found the same 21 known faults. This test used the scanner for macOS.

**Not tested:**

- The command of step 3 of the first import in Windows PowerShell 5.1. The CI job unpacks the generator in PowerShell 7. The other commands ran in Windows PowerShell 5.1.
- The download of a monthly update on Windows. The tests of the script use a substitute for `curl.exe`. The real download with `-Update` ran on macOS in PowerShell 7.
- A real Nexus or Artifactory server as the mirror. The tests used a simple web server with HTTP and without a password.
- A mirror with HTTPS and a certificate of your organization.
- A computer that needs a proxy for the internet.
