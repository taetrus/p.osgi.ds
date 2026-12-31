# SBOM of each product

This document tells you how to make the SBOM of each product. An SBOM lists all libraries of one product, with the version and the license of each. It also tells you how the tool `tools/sbom` works, and how to use it in a different Tycho project.

Contents:

- [Make the SBOMs](#make-the-sboms)
- [The two steps](#the-two-steps)
- [What `finish` changes](#what-finish-changes)
- [Exit codes](#exit-codes)
- [An unidentified bundle](#an-unidentified-bundle)
- [Project configuration](#project-configuration)
- [The generator](#the-generator)
- [Use in a different project](#use-in-a-different-project)
- [Tests and CI](#tests-and-ci)
- [Limits](#limits)

Related documents:

- [ADR 0002](adr/0002-make-the-sbom-from-the-built-product.md): why the SBOM comes from the built product.
- [GLOSSARY.md](../GLOSSARY.md): the words SBOM, library identity, unidentified bundle and hidden library.
- [build.md](build.md): the build and CI.

---

## Make the SBOMs

You need JDK 21 or later and a connection to `download.eclipse.org`. Do the commands from the repository root.

1. Build the products with the profile `sbom`:

   ```bash
   ./mvnw clean package -DskipTests -Psbom
   ```

2. Finish the SBOM of each product. On macOS:

   ```bash
   ( for product in distribution/target/products/*/; do
       tools/sbom/sbom.sh finish "distribution/target/sbom-raw/$(basename "$product")/distribution.json" "$product" \
         --config distribution/sbom/project.json -o distribution/target/sbom || exit
     done )
   ```

   On Windows, in PowerShell:

   ```powershell
   foreach ($product in Get-ChildItem distribution\target\products -Directory) {
     tools\sbom\sbom.bat finish "distribution\target\sbom-raw\$($product.Name)\distribution.json" $product.FullName --config distribution\sbom\project.json -o distribution\target\sbom
     if ($LASTEXITCODE -ne 0) { break }
   }
   ```

   Each loop stops at the first product that fails, and keeps the exit code of `finish`.

3. Read the result. `distribution/target/sbom/` contains one file for each of the five products, `<product>.cdx.json`. The format is CycloneDX JSON.

The build in step 1 took 18 seconds on macOS on 2026-12-31, with filled caches. The commands for Windows are **not tested** until the first run of the CI job `sbom`.

The normal build does not use the profile. It does not contact the Eclipse server.

---

## The two steps

| Step | Program | Output |
|------|---------|--------|
| 1. Generate | `tycho-sbom-plugin`, in the profile `sbom` of `distribution/pom.xml` | `distribution/target/sbom-raw/<product>/distribution.json` |
| 2. Finish | `tools/sbom`, command `finish` | `distribution/target/sbom/<product>.cdx.json` |

Do not give the raw SBOM to other people. It contains the local paths of your computer.

The generator reads the Windows folder of each product. One SBOM is sufficient for all platforms, because each of the five products has the same bundles on Windows and macOS. A comparison of the `plugins` folders on 2026-12-31 showed this.

---

## What `finish` changes

```text
sbom finish <raw-sbom> <product-folder> --config <project.json> -o <sbom-folder>
```

The name of the product is the name of the product folder.

| Raw SBOM of the generator | Finished SBOM |
|---------------------------|---------------|
| The subject is the generator. | The subject is the product, with its name, its version and the license of the project. |
| Entries of the type `data` describe p2 metadata. | These entries are gone, and no dependency refers to them. |
| Package addresses contain local `file:` addresses. | The local addresses are gone. |
| A library has the name and the version of its bundle, for example `ch.qos.logback.core`. | A library has its Maven name and version: the group `ch.qos.logback` and the name `logback-core`. The property `osgi:bundle-symbolic-name` keeps the name of the bundle. |
| Our own bundles have no license. | Our own bundles have the license of the project. |

**The Maven name is necessary for a correct scan.** A scanner compares the name with its fault data. We gave Logback Core 1.2.13 to `osv-scanner` 2.8.1 on 2026-12-31. With the bundle name, the scanner found no fault and gave the exit code 0. With the Maven name, it found 6 known faults.

---

## Exit codes

| Code | Meaning |
|------|---------|
| 0 | The finished SBOM is complete. |
| 1 | The command could not do its work. For example, the raw SBOM is missing or contains no library. |
| 2 | The command line is wrong. |
| 3 | A bundle, or a jar on the class path of a bundle, has no library identity. |

If the exit code is not 0, `finish` writes no SBOM. If it read the command line, it also deletes the SBOM of an earlier run. Thus an old file cannot look like a new result.

---

## An unidentified bundle

`finish` stops when a bundle has no library identity. A scanner cannot examine such a bundle, and it does not tell you. The message names each bundle:

```text
sbom: com.kk.pde.ds.product: these bundles have no library identity:
  - org.owasp.encoder 1.2.3 (plugins/org.owasp.encoder_1.2.3.jar)
```

- If the project makes the bundle, compare its name with `ownBundlePrefix` in the [project configuration](#project-configuration).
- If the bundle is from a different project, get it from a Maven repository. The generator then finds its Maven name.

The same rule applies to a jar on the class path of a bundle, also in our own bundles. The message then shows the bundle and the jar, for example `plugins/com.kk.pde.ds.chatbot_1.0.0.jar^lib/commonmark-0.21.0.jar`.

The products of this repository have no unidentified bundle.

---

## Project configuration

The file `distribution/sbom/project.json` contains all that is special to this project:

```json
{
  "ownBundlePrefix": "com.kk.pde.ds.",
  "license": {
    "id": "MIT"
  }
}
```

| Field | Meaning |
|-------|---------|
| `ownBundlePrefix` | The start of the name of each bundle that the project makes. These bundles need no library identity. The field cannot be empty, because each bundle would then be an own bundle. |
| `license` | The license of the project. Use `id` for a license of the [SPDX list](https://spdx.org/licenses/). Use `name` for a different license, for example `{"name": "Internal use"}`. |

---

## The generator

The profile runs the generator one time for each product. These rules come from tests with Tycho 5.0.4:

- Use the option `installation`. The option `installations` (plural) wrote no SBOM and reported success.
- Set the option `process-bundle-classpath`. Without it, the two commonmark jars in the chatbot bundle are missing.
- Give each product its own output folder, because the generator names its files after the Maven module.
- Set `xmlOutputs` and `index` also, although nobody uses these files. Without these options, the generator writes them into `distribution/target/`. All products share one address for them.
- Never set the option `advisory`. It sends the bundle names and the local paths of the project to `api.osv.dev`.

When you add a product, also add an execution for it to the profile. If you do not, `finish` gives the exit code 1 for this product.

### The address of the generator

The profile pins the generator to one build, in the property `sbom.generator.repository`. Eclipse publishes only nightly builds and can delete old ones. If the pinned build is gone, read [troubleshooting.md](troubleshooting.md#the-build-cannot-find-the-sbom-generator).

A closed network uses a local copy. Give its address on the command line:

```bash
./mvnw clean package -DskipTests -Psbom -Dsbom.generator.repository=file:/<folder>
```

The folder contains the unpacked ZIP file from the page of the pinned build (`CBI-p2-SBOM-Products-Updates-<build>.zip`). On 2026-12-31, this copy gave the same entries for all five products as the Eclipse server. That test had a network connection for the other downloads.

---

## Use in a different project

The tool does not contain a name of this project.

1. Copy the folder `tools/sbom`.
2. Copy the profile `sbom` into the pom that makes your products. Write one execution for each product.
3. Write your own project configuration.
4. If your repository has no Maven Wrapper two folders above the tool, build the tool with `mvn package`. The scripts `sbom.sh` and `sbom.bat` use the wrapper to build the tool one time.

The tool needs Java 17 or later. It has no runtime dependency.

---

## Tests and CI

The tests start the command line of the tool with small, recorded SBOMs:

```bash
./mvnw -f tools/sbom verify
```

CI runs these tests on macOS (job `build`) and on Windows (job `sbom`). The job `sbom` also does the Windows commands of [Make the SBOMs](#make-the-sboms) and examines the five SBOMs for local paths. Then it uploads them as the artifact `sbom`. This job is not a required check of `main`, because a fault of the Eclipse server must not block a merge.

On 2026-12-31, the five finished SBOMs agreed with the JSON schema of CycloneDX 1.7. CI does not do this check.

---

## Limits

- The SBOM does not list each hidden library. The generator finds a jar on the class path of a bundle, for example commonmark. It does not find Jetty in the Felix HTTP bundle, or jQuery in the WebConsole.
- The generator is **not tested** on Windows until the first run of the CI job `sbom`.
- There is no SBOM for the [fat JAR](fat-jar.md). It carries the bundles of the main product.
