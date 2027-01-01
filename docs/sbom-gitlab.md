# SBOMs in a GitLab pipeline

This document tells you how to make and scan the SBOMs in GitLab with Windows runners. The example pipeline is [`tools/sbom/gitlab/sbom.gitlab-ci.yml`](../tools/sbom/gitlab/sbom.gitlab-ci.yml). It is for a different Tycho project, also on a closed network. This repository uses GitHub and does not use the pipeline itself.

**Not tested:** a real GitLab server and a real GitLab runner. Our CI runs the commands of the jobs on Windows. Refer to [Tests](#tests).

Contents:

- [The three jobs](#the-three-jobs)
- [Before you start](#before-you-start)
- [Add the pipeline](#add-the-pipeline)
- [The old releases](#the-old-releases)
- [How the exit code gets to GitLab](#how-the-exit-code-gets-to-gitlab)
- [Tests](#tests)

Related documents:

- [sbom.md](sbom.md): how to make and scan the SBOMs, and the [procedure for a different project](sbom.md#use-in-a-different-project).
- [sbom-closed-network.md](sbom-closed-network.md): the import kit, the Maven mirror and the monthly update.
- [GLOSSARY.md](../GLOSSARY.md): the words of the SBOMs, for example known fault and accepted fault.

---

## The three jobs

```mermaid
flowchart LR
    MR["Merge request,<br/>default branch"] --> B["sbom"]
    T["Tag"] --> R["sbom-release"]
    S["Schedule"] --> O["sbom-old-releases"]
    B --> W["New known fault:<br/>warning"]
    R --> X["New known fault:<br/>the release stops"]
    R -->|"SBOMs"| P[("Package registry<br/>of the project")]
    P --> O
    K["Import kit"] --> B & R & O
```

| Result of the scan | `sbom` | `sbom-release` | `sbom-old-releases` |
|--------------------|--------|----------------|---------------------|
| No new known fault (exit code 0) | Passes | Passes and stores the SBOMs | Passes |
| A new known fault (exit code 4) | Warning | Fails and stores nothing | Fails |
| Each other exit code, for example for an unidentified bundle | Fails | Fails and stores nothing | Fails |

- **`sbom`** makes the SBOMs and scans them, for a merge request and for a push to the default branch. A change usually does not cause a new known fault, so the fault is only a warning. The report is a JUnit report, which GitLab shows in the merge request. GitLab compares it with the report of the default branch.
- **`sbom-release`** does the same for a tag. Then it stores the SBOMs in the package registry of the project.
- **`sbom-old-releases`** scans the stored SBOMs of all releases with the current fault data. It builds no product.

All functions of GitLab in this pipeline are in the free tier. The pipeline does not use the CycloneDX report of GitLab, because this report needs the Ultimate tier.

---

## Before you start

1. Do the [procedure for a different project](sbom.md#use-in-a-different-project) up to the step for GitLab. The commands must work on your computer.
2. Make sure that each Windows runner has these items:
   - Git, and PowerShell 7 or Windows PowerShell 5.1.
   - A JDK for your Tycho version, for example JDK 21 or later for Tycho 5. The variable `JAVA_HOME` gives its folder, and `java` is in the `PATH`.
   - The import kit and the unpacked generator. Do the steps 1 to 3 of [The first import](sbom-closed-network.md#the-first-import). The user account of the runner must be able to read the two folders.
3. Make sure that your repository has the Maven Wrapper, with Maven 3.9 or later. The pipeline starts `mvnw.cmd` and uses the variable `MAVEN_ARGS`, which older Maven versions do not know.

The runner does not need a `settings.xml` file. The pipeline uses [`tools/sbom/gitlab/settings.xml`](../tools/sbom/gitlab/settings.xml), which reads the addresses from the variables.

---

## Add the pipeline

1. Add these lines to your `.gitlab-ci.yml` file. Write your own values:

   ```yaml
   include:
     - local: tools/sbom/gitlab/sbom.gitlab-ci.yml

   variables:
     SBOM_MAVEN_MIRROR: https://nexus.example.org/repository/maven
     SBOM_KIT: C:/sbom/import-kit
     SBOM_GENERATOR: C:/sbom/generator
     SBOM_PRODUCTS: distribution
     SBOM_CONFIG: distribution/sbom/project.json
   ```

   | Variable | Value |
   |----------|-------|
   | `SBOM_MAVEN_MIRROR` | The address of the Maven mirror. It must not end with `/`. |
   | `SBOM_KIT` | The folder of the import kit on the runner. |
   | `SBOM_GENERATOR` | The folder of the unpacked generator on the runner. |
   | `SBOM_PRODUCTS` | The folder of the pom that makes the products. |
   | `SBOM_CONFIG` | The [project configuration](sbom.md#project-configuration) of the SBOM tool. |

   In the paths, write `/` and not `\`. We did not test a path with a space.

2. If your Windows runners do not have the tag `windows`, change `tags` of the three jobs in the example.
3. Put the job that publishes your release into a later stage than `sbom-release`. The example has no `stage`, so its jobs are in the stage `test`. If `sbom-release` fails, GitLab does not start the later stages.
4. Push the change in a merge request. Make sure that the job `sbom` runs and that the merge request shows the report.
5. Make the first release. Make sure that the package registry of the project contains the package `release-sboms`.
6. Add a schedule for the default branch, for example one time each week. Before the first release, `sbom-old-releases` fails, because there is no SBOM to scan.

**Merge request pipelines.** The job `sbom` runs in a merge request pipeline. If your other jobs run only in branch pipelines, GitLab makes two pipelines for one merge request. In this case, use the same `rules` for all jobs.

**The name of a tag.** The tag is the version of the package. GitLab accepts only letters, digits and the characters `_`, `.`, `+` and `-`, and no `..`. For a tag such as `release/1.0`, the job fails when it stores the SBOMs.

---

## The old releases

The report of `sbom-old-releases` gives the version of each product, and not the tag.

**A known fault in an old release fails the job.** Examine the fault for this release. If it can stay, write an entry into the [accepted faults file](sbom.md#accept-a-known-fault) on the default branch.

**Do not delete an entry too early.** The job uses the accepted faults file of the default branch for all releases. After an update of a library, an old release still contains the old library. If you delete the entry, the job reports the fault again. Keep the entry until you no longer support the releases with this library.

**The end of support.** To stop the scan of a release, delete its version of the package `release-sboms` in the package registry.

**A release from before the pipeline** has no stored SBOM, so the job does not scan it.

The job does not give its report to GitLab as a JUnit report. In one job, GitLab shows only one test for each name. The same known fault has the same name in two releases, so GitLab would not show one of them. Read the log of the job, or the file `target/known-faults.xml` in its artifacts.

---

## How the exit code gets to GitLab

The warning works only if the exit code 4 of `scan` gets to GitLab. The [source of the GitLab Runner](https://gitlab.com/gitlab-org/gitlab-runner/-/blob/main/shells/powershell.go) shows how this works in PowerShell. After each entry of `script`, the runner adds this line:

```powershell
if(!$?) { Exit &{if($LASTEXITCODE) {$LASTEXITCODE} else {1}} }
```

Thus the job ends with the exit code of the program, but only if the program is the last command of its entry. If you change the pipeline, obey these rules:

- Put `scan` into an entry of its own. With one more command after it in the same entry, the job passes.
- In a loop, examine `$LASTEXITCODE` after each program. If not, only the last program of the loop can stop the job.

---

## Tests

The CI job `sbom` of this repository does these checks on Windows:

1. It compares the pipeline with the schema of GitLab for pipelines. The program `check-jsonschema` contains this schema.
2. It compares the Maven settings of the example with the settings in [sbom-closed-network.md](sbom-closed-network.md#the-first-import). Only the addresses can be different.
3. It blocks the network. Then the script `.github/verify-windows/gitlab-example.ps1` runs the commands of the three jobs in the same way as the runner. It sends them to the input of PowerShell, with the line from [above](#how-the-exit-code-gets-to-gitlab) after each entry. A small local server is the substitute for the package registry.

The results on 2027-01-01:

| Job | Situation | Shell | Exit code |
|-----|-----------|-------|-----------|
| `sbom` | The five products have known faults that nobody accepted | Windows PowerShell 5.1 | 4 |
| `sbom` | The first product has an unidentified bundle | PowerShell 7 | 3 |
| `sbom-release` | A known fault that nobody accepted. The job stored nothing | PowerShell 7 | 4 |
| `sbom-release` | The server refuses the SBOMs | Windows PowerShell 5.1 | 1 |
| `sbom-release` | Each known fault is an accepted fault. The job stored the SBOMs | Both | 0 |
| `sbom-old-releases` | There is no stored release | Windows PowerShell 5.1 | 1 |
| `sbom-old-releases` | Two releases, and each known fault is an accepted fault | Windows PowerShell 5.1 | 0 |
| `sbom-old-releases` | Two releases with known faults that nobody accepted | PowerShell 7 | 4 |

Only the first test does the build. The others use its products. On the same day, we compared the pipeline with the schema in the source of GitLab and found no error.

**Not tested:**

- A real GitLab server and a real GitLab runner. This includes the `include` lines, the rules, the tags, the warning, and the JUnit report in a merge request.
- The package registry of GitLab. The local server knows only the three requests of the pipeline, as the GitLab documentation describes them.
- A GitLab server or a Maven mirror with HTTPS and a certificate of your organization.
- A runner that starts the jobs in a container.
