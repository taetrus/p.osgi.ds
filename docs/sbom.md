# SBOM of each product

This document tells you how to make the SBOM of each product, and how to scan it for known faults with no network. It also tells you how to show the result on a page. An SBOM lists all libraries of one product, with the version and the license of each. This document also tells you how the tool `tools/sbom` works, and how to use it in a different Tycho project. For a network with no internet connection, also read [sbom-closed-network.md](sbom-closed-network.md). For a GitLab pipeline, read [sbom-gitlab.md](sbom-gitlab.md).

Contents:

- [Make the SBOMs](#make-the-sboms)
- [Scan the SBOMs](#scan-the-sboms)
- [View the SBOMs](#view-the-sboms)
- [Dependabot alerts for the libraries](#dependabot-alerts-for-the-libraries)
- [The two steps](#the-two-steps)
- [What `finish` changes](#what-finish-changes)
- [Exit codes](#exit-codes)
- [The state of each bundle](#the-state-of-each-bundle)
- [An unidentified bundle](#an-unidentified-bundle)
- [The library identity file](#the-library-identity-file)
- [Project configuration](#project-configuration)
- [A target platform from a folder](#a-target-platform-from-a-folder)
- [The generator](#the-generator)
- [Use in a different project](#use-in-a-different-project)
- [Tests and CI](#tests-and-ci)
- [Limits](#limits)

Related documents:

- [ADR 0002](adr/0002-make-the-sbom-from-the-built-product.md): why the SBOM comes from the built product.
- [GLOSSARY.md](../GLOSSARY.md): the words of the SBOMs, for example library identity, hidden library, known fault, accepted fault and import kit.
- [sbom-closed-network.md](sbom-closed-network.md): the import kit, and how to make and scan the SBOMs with no internet connection.
- [sbom-gitlab.md](sbom-gitlab.md): an example pipeline for GitLab with Windows runners.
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

3. Read the result. `distribution/target/sbom/` contains one file for each of the five products, `<product>.cdx.json`. The format is CycloneDX JSON. To read them in a browser, refer to [View the SBOMs](#view-the-sboms).

The build in step 1 took 18 seconds on macOS on 2026-12-31, with filled caches. On the same day, the CI job `sbom` did the commands for Windows in PowerShell 7. The five SBOMs from Windows had the same libraries as the SBOMs from macOS.

The normal build does not use the profile. It does not contact the Eclipse server.

---

## Scan the SBOMs

The command `scan` compares finished SBOMs with a local copy of the public fault data. It needs no network, no product and no build. Thus it can also scan the SBOM of an old release.

### Get the scanner and the fault data

You need a connection to the internet for this procedure only. The result is the folder `import-kit/`. Git ignores it.

On Windows, one script makes the folder:

```powershell
powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 import-kit
```

The script also gets the files that a closed network needs. For the options, the checksums and the procedure for a closed network, refer to [sbom-closed-network.md](sbom-closed-network.md).

On macOS with Apple silicon, the script does not run. Use these commands:

```bash
curl -fL --create-dirs -o import-kit/osv-scanner https://github.com/google/osv-scanner/releases/download/v2.8.1/osv-scanner_darwin_arm64
echo "93c32a5854767fe0d99a5065ee082d9d9f62a20499b3dae2d0d7d21e62d84fe5  import-kit/osv-scanner" | shasum -a 256 -c - && chmod +x import-kit/osv-scanner
for ecosystem in Maven npm; do
  curl -fLR --create-dirs -o "import-kit/osv-scalibr/$ecosystem/all.zip" "https://osv-vulnerabilities.storage.googleapis.com/$ecosystem/all.zip" || break
done
TZ=UTC stat -f %Sm -t %F import-kit/osv-scalibr/*/all.zip | sort | head -1 > import-kit/fault-data-date.txt
```

For a different processor, get the file and its checksum from the [release page](https://github.com/google/osv-scanner/releases/tag/v2.8.1).

| File in `import-kit/` | Content |
|-----------------------|---------|
| `osv-scanner` or `osv-scanner.exe` | The scanner. |
| `osv-scalibr/Maven/all.zip`, `osv-scalibr/npm/all.zip` | The fault data. The npm data is necessary only if a product contains an npm library, for example jQuery. |
| `fault-data-date.txt` | The date of the fault data, for example `2026-12-31`. It is the older date of the two files on the server. |

`scan` reads only these files, and it does not change the folder.

### Do the scan

On macOS:

```bash
tools/sbom/sbom.sh scan distribution/target/sbom --kit import-kit --config distribution/sbom/project.json -o distribution/target/known-faults.xml
```

On Windows:

```powershell
tools\sbom\sbom.bat scan distribution\target\sbom --kit import-kit --config distribution\sbom\project.json -o distribution\target\known-faults.xml
```

The first argument is one SBOM, or a folder. In a folder, `scan` reads each file with the name `*.cdx.json`, also in the folders inside it. The name of one SBOM must also have this form, because the scanner selects the format by the name.

On 2026-12-31, the scan of the five products took 10 seconds on macOS. It found 21 known faults in the main product and 6 in each of the four other products. The project [accepts](#accept-a-known-fault) all of them, so the exit code was 0.

On the same day, the CI job `sbom` made the folder with the script in Windows PowerShell 5.1 and did the scan in PowerShell 7. The report had the same number of accepted faults and of libraries that are not checked as the report from macOS. On 2027-01-01, the scan also ran in Windows PowerShell 5.1, with the [example pipeline for GitLab](sbom-gitlab.md#tests).

### Read the report

The text report has one line for each product, each known fault, each accepted fault and each library that is not checked. This example shows some of the lines for a product with one fault that is not accepted:

```text
Fault data of 2026-12-31
com.kk.pde.ds.product 1.0.0.202612310951: known faults: 1, accepted faults: 20, examined libraries: 80, not checked: 7
  known fault: jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358): XSS in jQuery as used in Drupal, Backdrop CMS, and other products
  accepted fault: ch.qos.logback:logback-core 1.2.13: GHSA-25qh-j22f-pwp8 (CVE-2025-11226): QOS.CH logback-core is vulnerable to Arbitrary Code Execution through file processing
  not checked: jquery.cookies 2.2.0: We found no npm package of this library.
```

- **known fault:** in the report, a known fault that is not an accepted fault. The line gives the library, its version, the identifier in the fault data, the CVE number and a summary.
- **accepted fault:** a known fault that has an entry in the [accepted faults file](#accept-a-known-fault). It does not change the exit code.
- **not checked:** a bundle or a library with [no public identity](#a-library-with-no-public-identity), and the reason. The scanner does not examine it and does not tell this.
- **examined libraries:** the number of libraries with a library identity. Our own bundles are not in this number and not in the report.

The file after `-o` contains the same result in the JUnit XML format, for example for [GitLab](sbom-gitlab.md). Each product is a test suite. A known fault is a failed test case. An accepted fault and a library that is not checked are skipped test cases. GitLab finds the same test in a different pipeline by the names of the suite, the class and the test. Thus these names do not contain the version of the product, which changes with each build. The version is in the property `product-version`. We did not test the file with GitLab.

If the fault data is more than 45 days old, the report shows a warning. It also shows a warning if the date is missing or cannot be correct. The warnings do not change the exit code.

### Accept a known fault

The file `distribution/sbom/accepted-faults.toml` contains the accepted faults. People write it and review it in pull requests. The scanner applies the file, so it has the format of `osv-scanner`:

```toml
# CVE-2021-41182
[[IgnoredVulns]]
id = "GHSA-9gj3-hwp5-pmwc"
effectiveUntil = 2027-06-30
reason = "The fault is in the option altField of the date picker. No page script makes a date picker."
```

| Field | Meaning |
|-------|---------|
| `id` | The identifier from the report. You can also write the CVE number. |
| `effectiveUntil` | The review date. The acceptance ends at the start of this date, and the exit code is 4 again. |
| `reason` | How the project uses the library, and why the fault can stay. |

All three fields are mandatory. If an entry has no reason or no review date, `scan` stops with the exit code 3 and names the entry. The scanner itself accepts such an entry.

Do this procedure for a new known fault:

1. Read the description of the fault at `https://osv.dev/<id>`.
2. Find out if the product uses the faulty code. Examine the code, and also start the product if a request can reach the code. For example, no bundle sets the property for multipart requests. But a test showed that the WebConsole uses the faulty code of Commons FileUpload after a login.
3. If the fault can stay, write an entry. Write only facts that you examined. Mark each other statement as "not tested".
4. Set the review date to six months after the date of the entry.
5. Scan the SBOMs again. The report must show the fault as an accepted fault.
6. After the merge of the entry, dismiss the alerts of this fault on GitHub. Refer to [A new alert](#a-new-alert).

If the fault cannot stay, write no entry. The fault then stays in the report until you update the library.

**An entry applies to all products.** The format has no field for a product or a library. When a product gets a new library, read the accepted faults of this product in the report. Make sure that each reason is also correct for this product.

On the review date, examine the fault again and correct the reason. Do not change only the date. After an update of a library, delete the entries of the faults that are gone. The report does not tell that an entry has no effect.

Write only one entry for each fault. The tool refuses two entries with the same identifier. It does not refuse one entry with the GHSA identifier and one with the CVE number of the same fault. The later review date then applies.

The tool knows only the part of TOML that the example shows, and comments. Write each field on one line, with double quotation marks for a text and none for the date. In a text, write `\"` for a quotation mark and `\\` for a backslash. For each other line, `scan` stops with the exit code 1 and gives the number of the line. The scanner knows more, for example `[[PackageOverrides]]`, and this table can hide all faults of a library.

To see all faults as known faults, scan with a project configuration that has no field `acceptedFaults`. The CI job `sbom` does this too.

### A version that ends with a date

The version of our Jetty is `9.4.58.v20250814`. The fault data can give the last affected version without the date, for example `9.4.58`. The scanner sorts our version after `9.4.58` and does not report the fault. On 2026-12-31, `osv-scanner` 2.8.1 missed CVE-2025-11143 of Jetty for this reason. This was the only such fault in the five products.

Thus `scan` gives the scanner a copy of the SBOM that contains such a library two times, with and without the date. The SBOM itself does not change, and the report shows only the version with the date.

`scan` reports a fault of the version without the date only if the fault data names exactly this version as affected. Without this rule, a library that no longer has the fault gets a known fault. For example, the fault data says that Jetty `9.4.52.v20230823` is the first version without the fault GHSA-58qw-p7qm-5rvh. The scanner sorts `9.4.52` before this version.

This applies to a Maven version that ends with `.v` and eight digits.

### How `scan` uses the scanner

`scan` starts `osv-scanner` for each SBOM, always with the option `--offline`. If it finds a known fault and there is an accepted faults file, it starts the scanner a second time with this file. The faults that are only in the first result are the accepted faults. The scanner names them only in its log, and `scan` does not use this log. On 2026-12-31, the result with a blocked network was the same as with a network.

Only the exit code of the scanner tells if there is a known fault. With no fault data, `osv-scanner` 2.8.1 gave a result that looks clean, and the exit code 127. But the exit code does not tell each problem. In tests on 2026-12-31, the scanner did not report these problems correctly:

| Problem | Result of `osv-scanner` 2.8.1 | What `scan` does |
|---------|-------------------------------|------------------|
| The Maven data is missing or incomplete, and there is a fault in an npm library. | The exit code 1, as for a usual scan with a known fault. 13 of the 20 known faults were missing. | It examines the file of each necessary ecosystem before the scan. |
| The Maven data and the npm data contain no entry. | The exit code 0. | The same |
| One entry in the ZIP file is damaged. | One known fault was missing. The exit code and the log did not tell it. | It compares the checksum of each entry. This takes 2 seconds. |
| A file `osv-scanner.toml` is next to the SBOM. | The scanner used it and hid known faults. | It always names a configuration: an empty one, or the accepted faults file. Thus this file has no effect. |
| The fault data gives the last affected version without the date in our version. | One known fault was missing. | Refer to [A version that ends with a date](#a-version-that-ends-with-a-date). |

For each problem with the fault data, `scan` stops with the exit code 1 and names the file.

---

## View the SBOMs

The command `view` does the same scan as `scan` and writes the SBOM page. This is one HTML file for the people who maintain the project. It shows each library of each SBOM, with its license and its known faults.

1. Get the [scanner and the fault data](#get-the-scanner-and-the-fault-data).
2. Make the page. On macOS:

   ```bash
   tools/sbom/sbom.sh view distribution/target/sbom --kit import-kit --config distribution/sbom/project.json -o distribution/target/sbom-page.html
   ```

   On Windows:

   ```powershell
   tools\sbom\sbom.bat view distribution\target\sbom --kit import-kit --config distribution\sbom\project.json -o distribution\target\sbom-page.html
   ```

3. Open the file in a browser. The command does not open it.

The first argument is one SBOM or a folder, as for `scan`. The page lists each SBOM with the name and the version of its product. Thus one page can show more than one release of a product. It does not compare them.

| On the page | Meaning |
|-------------|---------|
| **Inside the bundle** | This is a hidden library. The column gives the bundle that contains it. |
| **State** | The known faults and the accepted faults of the library. Click the state to see each fault. An accepted fault shows its reason and its review date. |
| **Not checked** | The library has [no public identity](#a-library-with-no-public-identity), so the scanner did not examine it. Click the state to see the reason. |
| **Our own bundle** | The project makes this bundle. The scanner does not examine it. |
| **Search** | Finds a text in the name, the version, the license, the bundle and the identifiers of the faults, for example a CVE number. |
| **Show** | Shows only some of the libraries, for example the accepted faults, or the libraries with no license. |

- **The command `scan` is the check, not `view`.** The exit code of `view` is 0 also if there is a known fault. Use `scan` in a pipeline.
- **The page does not change.** When you open it, it compares its dates with the date of the computer. If the fault data is more than 45 days old, the page shows a warning. Then [get new fault data](#get-the-scanner-and-the-fault-data) and make the page again. The page also shows a warning if the review date of an accepted fault is over. Then [examine the fault again](#accept-a-known-fault) first.
- **The page loads nothing from the network.** It contains all its data. A click on the link of a fault opens `osv.dev`.
- **A library can be in two bundles.** Each of the two entries then shows the faults. The numbers at the top count each fault one time, as the report of `scan` does.
- **Each known fault of the scan is on the page.** A fault can be for a library that is not in the SBOM. `view` then stops with the exit code 1 and names the library. It also stops if the accepted faults file has no entry for an accepted fault.

CI also makes the page. To get it, download the artifact `known-faults` of the job `sbom`.

---

## Dependabot alerts for the libraries

Dependabot opens an alert when a library in the dependency graph of GitHub has a known fault. GitHub fills this graph from files such as the poms, and it cannot read the target platform. Thus CI sends the libraries of the five products to GitHub after each push to `main`. For a new fault, Dependabot then needs no build.

Only this repository needs this, so the SBOM tool has no command for it. Two CI jobs do the work:

1. The job `sbom` converts the five finished SBOMs to one file, the snapshot. This is the format of the [dependency submission API](https://docs.github.com/en/rest/dependency-graph/dependency-submission) of GitHub. The job examines the snapshot and uploads it as the artifact `dependency-snapshot`. It does this also for a pull request, so you can examine a change of the conversion before the merge.
2. The job `dependency-submission` sends the snapshot to GitHub. It runs only for a push to `main`. Only this job has the write permission for the repository. Thus it does not check out the repository, and it runs no code of the repository.

The file `.github/dependency-snapshot.jq` contains the conversion. To see the snapshot on your computer, [make the SBOMs](#make-the-sboms) first. Then use this command, which needs `jq`:

```bash
jq -n -f .github/dependency-snapshot.jq distribution/target/sbom/*.cdx.json
```

| In the finished SBOM | In the snapshot |
|----------------------|-----------------|
| Public library | Its [library identity](#the-library-identity-file), as a package address. Each product is a manifest of its own, so a library that is in more than one product is in more than one manifest. The location of the manifest is the product definition, for example `distribution/p2.product`. |
| Hidden library in a public library | It is `indirect`, and the public library names it. |
| Hidden library in our own bundle, for example commonmark | It is `direct`, because our own bundle is not in the snapshot. |
| Our own bundle | Not sent |
| Bundle or library with [no public identity](#a-library-with-no-public-identity) | Not sent. GitHub does not tell that something is missing. The [report of `scan`](#read-the-report) names these libraries as not checked. |

- **A new snapshot replaces the previous one.** Thus a library that is no longer in a product goes away. The API description tells that GitHub uses only the latest snapshot with the same `correlator` and the same `detector.name`. Do not change these two texts, because GitHub then also keeps the old snapshot.
- **Only the result `SUCCESS` passes.** The API description names two other results, `ACCEPTED` and `INVALID`. GitHub then did not change the dependency graph, although the HTTP status can be 201. The job then fails, and its log shows the answer.
- **The job is not a required check.** If the job `sbom` fails, the job `dependency-submission` does not run. GitHub then possibly keeps the libraries of the last successful run (not tested).
- **The automatic security updates of Dependabot must stay off.** Dependabot cannot change the target platform. This command must show `"enabled":false`: `gh api repos/taetrus/p.osgi.ds/automated-security-fixes`. It showed this on 2027-01-01.
- **An alert does not know the [accepted faults file](#accept-a-known-fault).** Thus GitHub also opens alerts for accepted faults, and a person must [dismiss them](#a-new-alert).

On 2027-01-01, we converted the five SBOMs on macOS, and the job `sbom` converted them on Windows. Each snapshot had the same 78 libraries for the main product and the same 34 for each of the four other products. The two snapshots agreed with the schema in the OpenAPI description of GitHub. CI does not do this check.

On the same day, the job `dependency-submission` sent three snapshots. These are the results:

| Test | Result |
|------|--------|
| Dependency graph | It had 43 packages before the first snapshot and 257 after it. It contains Jetty, jQuery and Logback. |
| Alerts | Dependabot opened 45 alerts: 21 for the main product and 6 for each of the four others. The report of `scan` has the same faults for the same libraries and products. All of them are accepted faults. |
| Replacement | The third snapshot was the first one with the locations of the manifests. After it, the graph contained only the five manifests with the new locations. |
| Time until the alerts | After the first snapshot, the alerts opened almost 10 hours later. This was some seconds after the next push to `main`. After the third snapshot, they opened in 12 seconds, with no push. We do not know the cause of this difference. |

Do not change the location of a manifest without a reason. After the third snapshot, the 45 alerts with the old locations got the state `fixed`. GitHub opened 45 new alerts for the new locations.

### A new alert

An open alert means a known fault that needs a decision. Do this procedure:

1. [Accept the fault](#accept-a-known-fault) with an entry in a pull request. If the fault cannot stay, leave the alert open until you update the library.
2. Wait for the merge of the pull request. Do not dismiss an alert because of an entry that is only on a branch. The merge is the approval of the maintainer.
3. Find the alerts of this fault. Each product that contains the library has its own alert:

   ```bash
   gh api --paginate 'repos/taetrus/p.osgi.ds/dependabot/alerts?state=open&per_page=100' --jq '.[] | "\(.number) \(.security_advisory.ghsa_id) \(.dependency.package.name) \(.dependency.manifest_path)"'
   ```

4. Make sure that the entry is for the same fault and the same library. Then dismiss each alert with the reason "tolerable risk" and a link to the entry:

   ```bash
   gh api -X PATCH repos/taetrus/p.osgi.ds/dependabot/alerts/<number> -f state=dismissed -f dismissed_reason=tolerable_risk -f dismissed_comment='Accepted fault until <review date>. Reason: <link>'
   ```

   Use a link that contains the commit and the line of the entry, because the line can change later. The comment can have 280 characters at most.

**A dismissed alert does not come back at the review date.** GitHub does not know this date. The scan in CI reports the fault again on that date, and the job `sbom` then shows a warning. If you do not accept the fault again, open its alerts again with `-f state=open`.

On 2027-01-01, we dismissed the 45 alerts with these commands. A dismissed alert stayed dismissed after CI sent the same libraries again. **Not tested:** a dismissed alert after an update of its library, or after a change of the location of its manifest.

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
| A jar on the class path of a bundle can be missing. Refer to [the generator](#the-generator). | Each jar on the class path is in the list `components` of its bundle. |
| Hidden libraries are missing, for example Jetty in the Felix HTTP bundle. | Each hidden library of the [library identity file](#the-library-identity-file) is in the list `components` of the bundle that contains it. |
| A bundle from a folder has no Maven name, for example a repacked jar. | The bundle has a public name, or a reason why it has none. If not, `finish` stops. Refer to [the state of each bundle](#the-state-of-each-bundle). |
| | A bundle or a hidden library with no public identity has the property `sbom:no-public-identity`. Its value is the reason. |
| | A changed library that `finish` identified by its own Maven details has the property `sbom:modified`. |

**The Maven name is necessary for a correct scan.** A scanner compares the name with its fault data. We gave Logback Core 1.2.13 to `osv-scanner` 2.8.1 on 2026-12-31. With the bundle name, the scanner found no fault and gave the exit code 0. With the Maven name, it found 6 known faults.

**The hidden libraries are necessary too.** On 2026-12-31, the same scanner found 7 known faults in the main product without the hidden libraries. With them, it found 20. The 13 others are in jQuery, jQuery UI, Jetty, Commons FileUpload 1.5 and Commons IO 2.11.0. The command `scan` finds [one more](#a-version-that-ends-with-a-date).

---

## Exit codes

| Code | Meaning for `finish` | Meaning for `scan` |
|------|----------------------|--------------------|
| 0 | The finished SBOM is complete. | There is no known fault, or each one is an accepted fault. |
| 1 | The command could not do its work. For example, the raw SBOM is missing or contains no library. Or a bundle of the SBOM is not in the product folder, or the library identity file has a mistake. | The command could not do its work. For example, the scanner or the fault data is missing, or the scanner gave an unexpected exit code. Or an SBOM is missing, or `finish` did not make it. Or the accepted faults file has a mistake. |
| 2 | The command line is wrong. | The command line is wrong. |
| 3 | A person must examine something. A bundle, or a jar on the class path of a bundle, has no library identity. Or an entry of the library identity file needs a [new review](#when-finish-asks-for-a-new-review). | A bundle in an SBOM has no library identity. This occurs if you give the project configuration of a different project. Or an [accepted fault](#accept-a-known-fault) has no reason or no review date. |
| 4 | Not used | There is a known fault that is not an accepted fault. |

The codes of `view` have the same meaning as the codes of `scan`, with one difference. `view` does not use the code 4. If it wrote the page, the code is 0, also with a known fault.

If a folder contains more than one SBOM, a problem with one of them is stronger than a known fault. Thus the exit code 4 always means that `scan` examined all SBOMs.

If the exit code is not 0, `finish` writes no SBOM. If the exit code is not 0 or 4, `scan` writes no report. If the exit code is not 0, `view` writes no page. If the command line is correct, each command deletes the output file of an earlier run first. Thus an old file cannot look like a new result.

---

## The state of each bundle

`finish` gives each bundle the first state of this table that applies:

| State | Condition | Result in the SBOM |
|-------|-----------|--------------------|
| 1. Our own bundle | The name starts with `ownBundlePrefix`. | The license of the project |
| 2. Identified by the generator | The generator found the public library with the same content. | The Maven name and version |
| 3. Identified by a person | An entry of the [library identity file](#the-library-identity-file) says `is`. | The name and version of the entry |
| 4. No public identity | An entry says `noPublicIdentity`. | The property `sbom:no-public-identity` with the reason |
| 5. Identified by its own Maven details | The bundle has Maven details in `META-INF/maven/`, and they name a public library. The content is different. | The Maven name and version, and the property `sbom:modified` |
| 6. Unidentified | No other state applies. | `finish` stops with the exit code 3 |

A bundle that is a directory gets the same treatment as a jar. A jar on the class path of a bundle also gets the same treatment. But it can have state 1 only if it is inside our own bundle.

**State 5** occurs for a repacked jar. The generator compares the jar with the public library that the Maven details name. If the content is different, it writes the public library only as the ancestor (`pedigree`), with a list of the changes. `finish` uses the name of this ancestor and keeps the list. State 5 does not apply in these two cases, so a person must decide:

- **The Maven details name a library that is not public.** The generator then writes no ancestor. A scanner has no fault data for this name.
- **The bundle has the Maven details of two or more libraries.** The ancestor can then be wrong. In a test on 2026-12-31, the generator selected one of two libraries. The bundle was neither of them.

An entry is stronger than the Maven details (state 5), because a person examined the bundle. An entry is not stronger than state 2. If an entry says something different from the generator, `finish` asks for a [new review](#when-finish-asks-for-a-new-review).

---

## An unidentified bundle

`finish` stops when a bundle has no library identity. A scanner cannot examine such a bundle, and its result does not contain the bundle. The message names each bundle:

```text
sbom: com.kk.pde.ds.product: these bundles have no library identity:
  - org.owasp.encoder 1.2.3 (plugins/org.owasp.encoder_1.2.3.jar)
```

- If the project makes the bundle, compare its name with `ownBundlePrefix` in the [project configuration](#project-configuration).
- If the bundle is from a different project, get it from a Maven repository if possible. The generator then finds its Maven name.
- If you must use this file and it is a public library, [add an entry](#add-an-entry) with `is`.
- If it is not a public library, [add an entry](#add-an-entry) with `noPublicIdentity`.

The same rule applies to a jar on the class path of a bundle, also in our own bundles. The message then shows the bundle and the jar, for example `plugins/com.kk.pde.ds.chatbot_1.0.0.jar^lib/commonmark-0.21.0.jar`. A jar that nobody identified always stops `finish`. If our own bundle contains a jar whose file name starts with `ownBundlePrefix`, this is a jar of the project. It needs no library identity.

To identify such a jar, add an entry for its bundle to the [library identity file](#the-library-identity-file). Write the path of the jar and its SHA-256 into `files`. The jar then gets the name, the version and the license of the entry. If a library has more than one jar, write each of them into `files`. If the jar is not a public library, use [`noPublicIdentity`](#a-library-with-no-public-identity).

The products of this repository have no unidentified bundle.

---

## The library identity file

The generator cannot see a library that is inside a different bundle, for example Jetty in the Felix HTTP bundle. It also cannot identify each bundle from a [folder](#a-target-platform-from-a-folder). The file `distribution/sbom/library-identities.json` records what a person found. People write it and review it in pull requests. All five products use the same file, so an entry for a bundle that is not in a product is not an error.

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
| `is` | The public library that the bundle is, as a package address. |
| `noPublicIdentity` | The reason why the bundle has [no public identity](#a-library-with-no-public-identity). |
| `contains` | The libraries in the bundle. |
| `library` | The library identity as a package address. It is mandatory for a public library: `pkg:maven/<group>/<name>@<version>`, `pkg:npm/<name>@<version>` or `pkg:npm/%40<scope>/<name>@<version>`. |
| `license` | Optional. The license of the library, or of the bundle if the entry has `is` or `noPublicIdentity`. Write it with one of the fields `id`, `name` or `expression`. Refer to the [project configuration](#project-configuration). |
| `files` | The path of each file of the library in the bundle, and its SHA-256. It is mandatory for our own bundles, because their version does not tell if a file changed. For other bundles, it is necessary only to identify a jar. |

A jar that the generator identified needs no entry, for example commonmark. If an entry names the same library, the SBOM lists it one time, with the license of the entry. If an entry names a different library for this jar, the SBOM lists both. For a changed jar, also write the path of the jar into `files`. Without this path, the SBOM lists the library two times.

Each entry needs `is`, `noPublicIdentity` or `contains`. An entry can have `contains` together with one of the other two, but not `is` together with `noPublicIdentity`. An entry for our own bundle can have only `contains`. Write one entry for each version of a bundle:

```json
{ "bundle": "org.owasp.encoder", "version": "1.2.3",
  "is": "pkg:maven/org.owasp.encoder/encoder@1.2.3", "license": { "id": "BSD-3-Clause" } }
```

A mistake in the file gives the exit code 1. Examples are an unknown field, a wrong package address and two entries for the same version of a bundle.

### A library with no public identity

Some libraries are not in Maven Central or in the npm registry, or not with their version. A scanner cannot examine them. In `contains`, write `name` and `noPublicIdentity` in place of `library`. Also write `version` if you know it:

```json
{ "name": "jquery.cookies", "version": "2.2.0", "license": { "id": "MIT" },
  "noPublicIdentity": "We found no npm package of this library." }
```

For a full bundle, for example from a vendor, write `noPublicIdentity` next to `bundle` and `version`:

```json
{ "bundle": "com.vendor.sdk", "version": "4.2.0", "noPublicIdentity": "A vendor sells it." }
```

The library or bundle is then in the SBOM, with the property `sbom:no-public-identity`. The command `scan` reads this property and [reports the library as not checked](#read-the-report), because the result of a scanner does not contain such a library. On 2026-12-31, `osv-scanner` 2.8.1 wrote only the line `Neither CPE nor PURL found` into its log for each of the seven libraries of this type. It writes the same line for each of our own bundles, and the exit code does not change.

The reason is mandatory. Do not use the name of a public library that is only similar. The scanner then reports the faults of a different library.

### Add an entry

1. Find the libraries in the bundle, and find out if the bundle itself is a public library. Examine its packages, its browser files, `META-INF/DEPENDENCIES`, `META-INF/NOTICE` and the poms in `META-INF/maven/`.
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
| The entry says something different from the generator. | The generator compared the content with the public library. Correct `is`, or delete `is` or `noPublicIdentity` from the entry. |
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
  "libraryIdentities": "library-identities.json",
  "acceptedFaults": "accepted-faults.toml"
}
```

| Field | Meaning |
|-------|---------|
| `ownBundlePrefix` | The start of the name of each bundle that the project makes. These bundles need no library identity. The field cannot be empty, because each bundle would then be an own bundle. |
| `license` | The license of the project. Use `id` for a license of the [SPDX list](https://spdx.org/licenses/). Use `name` for a different license, for example `{"name": "Internal use"}`. Use `expression` for more than one license, for example `{"expression": "Apache-2.0 OR EPL-1.0"}`. |
| `libraryIdentities` | The location of the [library identity file](#the-library-identity-file), relative to the project configuration. The field is mandatory. Without it, nobody sees that the hidden libraries are missing. |
| `acceptedFaults` | Optional. The location of the [accepted faults file](#accept-a-known-fault), relative to the project configuration. Without it, `scan` accepts no fault. |

---

## A target platform from a folder

Some projects have a target platform that is only a folder with jars and directories. The bundles then have no Maven address. The generator identifies a jar without changes if the jar has Maven details. It does not identify the other bundles. This table shows a test with Tycho 5.0.4 on macOS on 2026-12-31:

| Bundle in the folder | Generator | State in the finished SBOM |
|----------------------|-----------|----------------------------|
| Jar without changes, with Maven details | Identified | 2 |
| Repacked jar, with Maven details | Only the ancestor | 5 |
| Repacked jar, without Maven details | Not identified | 3, with the entry `is` |
| Jar without changes that has no Maven details (`org.eclipse.osgi`) | Not identified | 3, with the entry `is` |
| Vendor jar with a public jar on its class path | Only the jar inside | 4, and the jar inside has state 2 |
| Vendor jar whose Maven details are not public | Not identified | 4 |
| Vendor bundle that is a directory | Not identified | 4 |

Without the name, a scan misses faults and reports success. On 2026-12-31, we gave the raw SBOM of this product to `osv-scanner` 2.8.1. It found no fault and gave the exit code 0. In the finished SBOM, it found one fault in Commons FileUpload 1.5 and one in the repacked Commons IO 2.11.0.

Do this procedure for such a project:

1. Do the steps 1 to 4 of [Use in a different project](#use-in-a-different-project), with an empty library identity file.
2. Build the products and finish the SBOMs. `finish` stops with the exit code 3 and names each unidentified bundle.
3. [Add an entry](#add-an-entry) for each of these bundles. Write `is` or `noPublicIdentity`.
4. Examine the class path and the content of each vendor bundle. If you find a public library that the generator did not find, write it into `contains`.
5. Finish the SBOMs again. The exit code must be 0.
6. Examine each library with the property `sbom:modified`. Read its `pedigree`. If the bundle is not a changed copy of this library, add an entry for the bundle.

When you replace a jar in the folder and the version of the bundle changes, `finish` asks for a new review. If the version stays the same, `finish` compares only the files that the entry names in `files`. Thus, if a vendor delivers new content with the same version, examine the entry by hand.

### The small test product

`tools/sbom/folder-product` is an example of such a project. It has at least one bundle for each row of the table, and our own bundle. The build downloads or makes these bundles, so the repository does not contain them. The product is not a part of the main build. On macOS:

```bash
./mvnw -f tools/sbom/folder-product clean package
./mvnw -f tools/sbom test -Dtest=FolderProductTest -Dfolder.product=folder-product -Dimport.kit=../../import-kit
```

On Windows, in PowerShell:

```powershell
.\mvnw.cmd -f tools/sbom/folder-product clean package
.\mvnw.cmd -f tools/sbom test "-Dtest=FolderProductTest" "-Dfolder.product=folder-product" "-Dimport.kit=..\..\import-kit"
```

On 2026-12-31, the CI job `sbom` did the commands for Windows in PowerShell 7, and the tests passed.

The first command makes the product and its raw SBOM. The second command finishes this SBOM two times. With the entries in `folder-product/sbom/library-identities.json`, the exit code must be 0 and each bundle must have the expected state. Without an entry, the exit code must be 3 and the message must name each unidentified bundle.

The option `import.kit` gives the folder with the [scanner and the fault data](#get-the-scanner-and-the-fault-data), relative to `tools/sbom`. The second command then also scans the finished SBOM. The report must name the three vendor bundles as not checked. It must also contain known faults of Commons FileUpload 1.5 and of the repacked Commons IO 2.11.0. A second test accepts these two faults, one of them with a review date in the past. The scanner must accept only the other one. Without this option, the two tests of the scan do not run.

---

## The generator

The profile runs the generator one time for each product. These rules come from tests with Tycho 5.0.4:

- Use the option `installation`. The option `installations` (plural) wrote no SBOM and reported success.
- Set the option `process-bundle-classpath`. Without it, the two commonmark jars in the chatbot bundle are missing.
- Do not trust its list of the jars on the class path of a bundle. In tests on 2026-12-31, it did not list the jars of a bundle whose manifest was not the first file. This can occur in a repacked bundle. It also did not list a jar if the class path had the form `./lib/a.jar` or `/lib/a.jar`. Thus `finish` reads the class path from each bundle in the product folder. If the generator did not list a jar, `finish` adds it as an unidentified jar.
- Give each product its own output folder, because the generator names its files after the Maven module.
- Set `xmlOutputs` and `index` also, although nobody uses these files. Without these options, the generator writes them into `distribution/target/`. All products share one address for them.
- Never set the option `advisory`. It sends the bundle names and the local paths of the project to `api.osv.dev`.

When you add a product, also add an execution for it to the profile. If you do not, `finish` gives the exit code 1 for this product.

### The address of the generator

The profile pins the generator to one build, in the property `sbom.generator.repository`. Eclipse publishes only nightly builds and can delete old ones. If the pinned build is gone, read [troubleshooting.md](troubleshooting.md#the-build-cannot-find-the-sbom-generator).

A closed network uses a local copy from the import kit. Refer to [sbom-closed-network.md](sbom-closed-network.md#the-first-import).

---

## Use in a different project

The tool does not contain a name of this project. It needs Java 17 or later and has no runtime dependency.

1. Copy the folder `tools/sbom`. If your repository has no Maven Wrapper two folders above the tool, build the tool with `mvn package`. The scripts `sbom.sh` and `sbom.bat` use the wrapper to build the tool one time.
2. Copy the profile `sbom` from `distribution/pom.xml` into the pom that makes your products. Write one execution for each product, with its own folder `target/sbom-raw/<product>`.
3. Write your own [project configuration](#project-configuration) and your own library identity file. A file without an entry is `{"bundles": []}`. Do not copy the accepted faults of this project, because the reasons apply only to its products.
4. On a closed network, do [the first import](sbom-closed-network.md#the-first-import). If your repository has the script `import-kit.ps1` but no `distribution/pom.xml`, give the pom with the profile `sbom` to the script with the option `-Pom`.
5. [Make the SBOMs](#make-the-sboms). If `finish` stops with the exit code 3, it names the unidentified bundles. [Add the first entries](#add-an-entry) to the library identity file, and finish the SBOMs again until the exit code is 0. The tool does not find each hidden library. Thus also examine the bundles from a vendor and the bundles with browser files.
6. [Scan the SBOMs](#scan-the-sboms). For each known fault, update the library, or [accept the fault](#accept-a-known-fault). To see all libraries in a browser, make the [SBOM page](#view-the-sboms).
7. For GitLab, add the example pipeline. Refer to [sbom-gitlab.md](sbom-gitlab.md).

---

## Tests and CI

The tests start the command line of the tool with small, recorded SBOMs. In the tests of `scan` and `view`, a small substitute program gives recorded results of `osv-scanner`:

```bash
./mvnw -f tools/sbom verify
```

The rules of the SBOM page that do not need a browser are in `src/main/resources/sbom-page.js`, for example the search and the warnings. They have tests for the test runner of Node. [ADR 1](adr/0001-test-the-terminal-page-with-the-node-test-runner.md) gives the reason for this test runner. The tests need no packages and no build, and the Maven build does not run them:

```bash
node --test tools/sbom/src/test/js/sbom-page.test.js
```

No automatic test examines the layout of the page and the clicks. After a change of `sbom-page.html`, make a page and examine it in a browser. Use each filter, the search and a different product, and click a fault.

CI runs the Maven tests on macOS (job `build`) and on Windows (job `sbom`), and the Node tests in the job `build`. The job `sbom` also does these steps:

1. It does the Windows commands of [Make the SBOMs](#make-the-sboms) and examines the five SBOMs for local paths.
2. It converts the SBOMs to the snapshot for GitHub and examines it. Refer to [Dependabot alerts for the libraries](#dependabot-alerts-for-the-libraries). The step fails if a product is missing, if the location of a product is wrong, or if the snapshot contains our own bundle. It also fails if Logback, Jetty, jQuery or commonmark is missing.
3. It tests the script of the import kit in Windows PowerShell 5.1. Then it makes the import kit with this script and examines the checksums, also with one changed file. A cache keeps the kit for one week. A change of the script or of `distribution/pom.xml` makes a new kit.
4. It scans the five SBOMs with the real scanner and the accepted faults file. The exit code 4 gives only a warning, because a pull request does not cause a new known fault. The exit codes 1, 2 and 3 fail the job. Then it makes the [SBOM page](#view-the-sboms) of the five SBOMs.
5. It scans the SBOMs again without the accepted faults file and examines the report of the main product. If the report contains no known fault of Logback, Jetty or jQuery, the job fails. It also fails if CVE-2025-11143 of Jetty is missing. This step shows that the scan really finds faults. It does not compare the number, because the fault data changes.
6. It compares the [example pipeline for GitLab](sbom-gitlab.md) with the schema of GitLab. Then it makes and scans the SBOMs again with the commands of this pipeline and with the network blocked. Refer to [sbom-closed-network.md](sbom-closed-network.md#tests).
7. It does the commands of [the small test product](#the-small-test-product).
8. It uploads the five SBOMs as the artifact `sbom`. In step 2, it uploads the snapshot as the artifact `dependency-snapshot`. In step 4, it uploads the report and the SBOM page as the artifact `known-faults`.

On 2026-12-31, the job did step 1 and the steps 3 to 8, and they passed. At that time, the job did not make the SBOM page. On 2027-01-01, it also did step 2 and uploaded the snapshot.

This job is not a required check of `main`. It reads from the Eclipse server and from the server with the fault data, and a fault of these servers must not block a merge.

On 2026-12-31, the five finished SBOMs agreed with the JSON schema of CycloneDX 1.7. CI does not do this check.

The job `sbom` also compares the SHA-256 of the browser files on Windows. The file `.gitattributes` keeps their line endings, because Git for Windows can change them. A test on macOS with the setting `core.autocrlf=true` showed that the SHA-256 of all four files changed without this rule.

---

## Limits

- The tool does not find a new hidden library. A person must add it to the [library identity file](#the-library-identity-file). The tool asks for a new review only when a bundle or a file of an entry changes. It also asks when an entry says something different from the generator.
- The tool does not find a wrong bundle name in an entry, because the entry can be for a different product. Examine the SBOM after you add an entry.
- A vendor bundle can contain the Maven details of only one library, which is a library inside it. The bundle then gets the name of this library and the property `sbom:modified`. The scanner examines the library, but the SBOM does not tell that the bundle has no public identity. Add an entry with `noPublicIdentity` and `contains`.
- The tool does not compare the `id` of a license with the SPDX list.
- `scan` and `view` accept only an SBOM that `finish` made. Other SBOMs can have the name of the bundle in the name field, and the scanner then misses known faults.
- If a product has no library with a library identity, `scan` does not start the scanner for it. The report then shows 0 examined libraries, and the exit code is 0 if there is no other problem.
- `scan` compares the checksums in the ZIP files of the fault data. It does not know if the public server delivered wrong data.
- The SBOM does not list source code that a project copied into its own packages, for example one class of Commons Collections in `org.eclipse.equinox.registry`. It is not a library with a name and a version.
- An older CI run can send its snapshot after a newer run. GitHub then possibly shows the older libraries until the next push to `main` (not tested).
- There is no SBOM for the [fat JAR](fat-jar.md). It carries the bundles of the main product.
