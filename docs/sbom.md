# SBOM of each product

This document tells you how to make the SBOM of each product. An SBOM lists all libraries of one product, with the version and the license of each. It also tells you how the tool `tools/sbom` works, and how to use it in a different Tycho project.

Contents:

- [Make the SBOMs](#make-the-sboms)
- [The two steps](#the-two-steps)
- [What `finish` changes](#what-finish-changes)
- [Exit codes](#exit-codes)
- [An unidentified bundle](#an-unidentified-bundle)
- [The library identity file](#the-library-identity-file)
- [Project configuration](#project-configuration)
- [The generator](#the-generator)
- [Use in a different project](#use-in-a-different-project)
- [Tests and CI](#tests-and-ci)
- [Limits](#limits)

Related documents:

- [ADR 0002](adr/0002-make-the-sbom-from-the-built-product.md): why the SBOM comes from the built product.
- [GLOSSARY.md](../GLOSSARY.md): the words SBOM, library identity, library identity file, unidentified bundle and hidden library.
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

The build in step 1 took 18 seconds on macOS on 2026-12-31, with filled caches. On the same day, the CI job `sbom` did the commands for Windows in PowerShell 7. The five SBOMs from Windows had the same libraries as the SBOMs from macOS.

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
| Hidden libraries are missing, for example Jetty in the Felix HTTP bundle. | Each hidden library of the [library identity file](#the-library-identity-file) is in the list `components` of the bundle that contains it. |
| | A hidden library with no public identity has the property `sbom:no-public-identity`. Its value is the reason. |

**The Maven name is necessary for a correct scan.** A scanner compares the name with its fault data. We gave Logback Core 1.2.13 to `osv-scanner` 2.8.1 on 2026-12-31. With the bundle name, the scanner found no fault and gave the exit code 0. With the Maven name, it found 6 known faults.

**The hidden libraries are necessary too.** On 2026-12-31, the same scanner found 7 known faults in the main product without the hidden libraries. With them, it found 20. The 13 others are in jQuery, jQuery UI, Jetty, Commons FileUpload 1.5 and Commons IO 2.11.0.

---

## Exit codes

| Code | Meaning |
|------|---------|
| 0 | The finished SBOM is complete. |
| 1 | The command could not do its work. For example, the raw SBOM is missing or contains no library, or the library identity file has a mistake. |
| 2 | The command line is wrong. |
| 3 | A person must examine something. A bundle, or a jar on the class path of a bundle, has no library identity. Or an entry of the library identity file needs a [new review](#when-finish-asks-for-a-new-review). |

If the exit code is not 0, `finish` writes no SBOM. If it read the command line, it also deletes the SBOM of an earlier run. Thus an old file cannot look like a new result.

---

## An unidentified bundle

`finish` stops when a bundle has no library identity. A scanner cannot examine such a bundle, and its result does not contain the bundle. The message names each bundle:

```text
sbom: com.kk.pde.ds.product: these bundles have no library identity:
  - org.owasp.encoder 1.2.3 (plugins/org.owasp.encoder_1.2.3.jar)
```

- If the project makes the bundle, compare its name with `ownBundlePrefix` in the [project configuration](#project-configuration).
- If the bundle is from a different project, get it from a Maven repository. The generator then finds its Maven name.

The same rule applies to a jar on the class path of a bundle, also in our own bundles. The message then shows the bundle and the jar, for example `plugins/com.kk.pde.ds.chatbot_1.0.0.jar^lib/commonmark-0.21.0.jar`. A jar that nobody identified always stops `finish`. A jar whose name starts with `ownBundlePrefix` is a jar of the project, so it needs no library identity.

To identify such a jar, add an entry for its bundle to the [library identity file](#the-library-identity-file). Write the path of the jar and its SHA-256 into `files`. The jar then gets the name, the version and the license of the entry. If a library has more than one jar, write each of them into `files`. If the jar is not a public library, use [`noPublicIdentity`](#a-library-with-no-public-identity).

The products of this repository have no unidentified bundle.

---

## The library identity file

The generator cannot see a library that is inside a different bundle, for example Jetty in the Felix HTTP bundle. The file `distribution/sbom/library-identities.json` records these hidden libraries. People write it and review it in pull requests. All five products use the same file, so an entry for a bundle that is not in a product is not an error.

```json
{
  "bundles": [
    {
      "bundle": "org.apache.felix.metatype",
      "version": "1.2.4",
      "contains": [
        { "library": "pkg:maven/net.sf.kxml/kxml2@2.2.2", "license": { "name": "BSD License" } }
      ]
    },
    {
      "bundle": "com.kk.pde.ds.webconsole.terminal",
      "contains": [
        {
          "library": "pkg:npm/%40xterm/addon-fit@0.11.0",
          "license": { "id": "MIT" },
          "files": {
            "res/addon-fit.js": "ba3ea256ce0620a0992a197d6c9baea64823fc93d8da07a9e366ca9943c18527"
          }
        }
      ]
    }
  ]
}
```

| Field | Meaning |
|-------|---------|
| `bundle` | The name of the bundle (`Bundle-SymbolicName`). |
| `version` | The exact version of the bundle. It is mandatory for a bundle from a different project. If two products contain different versions of the bundle, write one entry for each version. An entry for our own bundle has no version, because it changes with each build. |
| `contains` | The libraries in the bundle. |
| `library` | The library identity as a package address. It is mandatory for a public library: `pkg:maven/<group>/<name>@<version>`, `pkg:npm/<name>@<version>` or `pkg:npm/%40<scope>/<name>@<version>`. |
| `license` | Optional. The license of the library, with one of the fields `id`, `name` or `expression`. Refer to the [project configuration](#project-configuration). |
| `files` | The path of each file of the library in the bundle, and its SHA-256. It is mandatory for our own bundles, because their version does not tell if a file changed. For other bundles, it is necessary only to identify a jar. |

A jar that the generator identified needs no entry, for example commonmark. If an entry names the same library, the SBOM lists it one time, with the license of the entry. If an entry names a different library for this jar, the SBOM lists both.

A mistake in the file gives the exit code 1, for example an unknown field or a wrong package address.

### A library with no public identity

Some libraries are not in Maven Central or in the npm registry, or not with their version. A scanner cannot examine them. Write `name` and `noPublicIdentity` in place of `library`. Also write `version` if you know it:

```json
{ "name": "jquery.cookies", "version": "2.2.0", "license": { "id": "MIT" },
  "noPublicIdentity": "We found no npm package of this library." }
```

The library is then in the SBOM, with the property `sbom:no-public-identity`. A scan report needs this property, because the result of a scanner does not contain such a library. On 2026-12-31, `osv-scanner` 2.8.1 wrote only the line `Neither CPE nor PURL found` into its log for each of the seven libraries of this type. It writes the same line for each of our own bundles, and the exit code does not change.

The reason is mandatory. Do not use the name of a public library that is only similar. The scanner then reports the faults of a different library.

### Add an entry

1. Find the libraries in the bundle. Examine its packages, its browser files, `META-INF/DEPENDENCIES`, `META-INF/NOTICE` and the poms in `META-INF/maven/`.
2. Compare each library with the public one. Get the jar or the npm package of the version that you think is correct. The classes or files in the bundle must have the same content. A version in a file name or in a pom is not a proof. If you find no public library with this content, the library has [no public identity](#a-library-with-no-public-identity).
3. Write the entry. If you do not know the SHA-256 of a file, write `?`.
4. Finish the SBOMs again (step 2 of [Make the SBOMs](#make-the-sboms)). For each `?`, `finish` stops and shows the SHA-256 of the file in the product. Copy the value into the entry.

### When `finish` asks for a new review

`finish` gives the exit code 3 and names the bundle:

```text
sbom: com.kk.pde.ds.product: examine these entries of distribution/sbom/library-identities.json again:
  - com.kk.pde.ds.webconsole.terminal: the file res/xterm.js changed, its SHA-256 is now 14903579ff54664cd72f8e8699e6961a6272c21863ec1c3b118cdc8af5d4a972
  - org.apache.felix.http.jetty: the entry is for version 4.2.30, and the product contains version 4.2.32
```

| Message | Procedure |
|---------|-----------|
| The entry is for a different version. | The new bundle can contain other libraries or other versions. Do steps 1 and 2 of [Add an entry](#add-an-entry) for the new version. Then correct the libraries and the version of the entry. |
| A file changed. | Find the version of the new file. Then correct `library` and the SHA-256. If nobody changed the file, read [troubleshooting.md](troubleshooting.md#the-sbom-tool-reports-a-changed-browser-file-that-nobody-changed). |
| A file is missing. | If the library is gone, delete it from the entry. If the file has a new name, correct the path. |

Do not change only the version or the SHA-256 to make the message go away. The SBOM then has a wrong version, and the scanner does not find the faults of the correct one.

`finish` examines the files in the product, and not in the repository. If the product has a copy of the bundle for Windows and for macOS, it examines the two copies.

### The entries of this repository

On 2026-12-31, we examined the packages and the browser files of all bundles in the five products. 12 bundles contain 52 hidden libraries. Seven of them have no public identity: five old browser libraries in the WebConsole, and the Felix Resolver and the OSGi API in Equinox. The other 45 are public libraries. For 43 of these, the classes or files in the bundle have the same content as in the public library. These two are different:

- **Felix Utils 1.11.2 in Felix File Install 3.7.4.** The build of File Install gives the packages a new name, so the content is different. The version comes from the pom in the bundle.
- **jQuery UI 1.12.1 in the WebConsole.** The file is the same as in the npm package `jquery-ui-dist` 1.12.1. The entry has the name `jquery-ui`, because the fault data uses this name.

[Limits](#limits) tells which content has no entry.

---

## Project configuration

The file `distribution/sbom/project.json` contains all that is special to this project:

```json
{
  "ownBundlePrefix": "com.kk.pde.ds.",
  "license": {
    "id": "MIT"
  },
  "libraryIdentities": "library-identities.json"
}
```

| Field | Meaning |
|-------|---------|
| `ownBundlePrefix` | The start of the name of each bundle that the project makes. These bundles need no library identity. The field cannot be empty, because each bundle would then be an own bundle. |
| `license` | The license of the project. Use `id` for a license of the [SPDX list](https://spdx.org/licenses/). Use `name` for a different license, for example `{"name": "Internal use"}`. Use `expression` for more than one license, for example `{"expression": "Apache-2.0 OR EPL-1.0"}`. |
| `libraryIdentities` | The location of the [library identity file](#the-library-identity-file), relative to the project configuration. The field is mandatory. Without it, nobody sees that the hidden libraries are missing. |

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
3. Write your own project configuration and your own library identity file. A file without an entry is `{"bundles": []}`.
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

The job `sbom` also compares the SHA-256 of the browser files on Windows. The file `.gitattributes` keeps their line endings, because Git for Windows can change them. A test on macOS with the setting `core.autocrlf=true` showed that the SHA-256 of all four files changed without this rule.

---

## Limits

- The tool does not find a new hidden library. A person must add it to the [library identity file](#the-library-identity-file). The tool only asks for a new review when a bundle or a file of an entry changes.
- The tool does not find a wrong bundle name in an entry, because the entry can be for a different product. Examine the SBOM after you add an entry.
- The tool does not compare the `id` of a license with the SPDX list.
- The SBOM does not list source code that a project copied into its own packages, for example one class of Commons Collections in `org.eclipse.equinox.registry`. It is not a library with a name and a version.
- There is no SBOM for the [fat JAR](fat-jar.md). It carries the bundles of the main product.
