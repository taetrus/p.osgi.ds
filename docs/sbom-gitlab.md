# SBOMs in a GitLab pipeline

This document tells you how to make and scan the SBOMs in GitLab with Windows runners. The example pipeline is [`tools/sbom/gitlab/sbom.gitlab-ci.yml`](../tools/sbom/gitlab/sbom.gitlab-ci.yml). It is for a different Tycho project, also on a closed network. This repository uses GitHub and does not use the pipeline itself.

The three jobs run on GitLab.com with its hosted Windows runners. Each job gets a new computer there, so a `before_script` must first make the import kit and unpack the generator. On these runners, a new known fault fails the job `sbom` and does not give a warning. Refer to [Runners that lose the exit code](#runners-that-lose-the-exit-code).

**Not tested:** a runner of your own, for example with the shell executor. Our CI runs the commands of the jobs on Windows in the same way as this runner. Refer to [Tests](#tests).

Contents:

- [The three jobs](#the-three-jobs)
- [Before you start](#before-you-start)
- [Add the pipeline](#add-the-pipeline)
- [The old releases](#the-old-releases)
- [How the exit code gets to GitLab](#how-the-exit-code-gets-to-gitlab)
- [Runners that lose the exit code](#runners-that-lose-the-exit-code)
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

In this document, a new known fault is a known fault that is not an [accepted fault](sbom.md#accept-a-known-fault).

| Result of the scan | `sbom` | `sbom-release` | `sbom-old-releases` |
|--------------------|--------|----------------|---------------------|
| No new known fault (exit code 0) | Passes | Passes and stores the SBOMs | Passes |
| A new known fault (exit code 4) | Warning | Fails and stores nothing | Fails |
| Each other exit code, for example for an unidentified bundle | Fails | Fails and stores nothing | Fails |

- **`sbom`** makes the SBOMs and scans them, for a merge request and for a push to the default branch. A change usually does not cause a new known fault, so the fault is only a warning. The report is a JUnit report. GitLab shows such a report in the merge request and [compares it](https://docs.gitlab.com/ci/testing/unit_test_reports/) with the report of the target branch. The example makes this report only for the default branch.
- **`sbom-release`** does the same for a tag. Then it stores the SBOMs in the package registry of the project.
- **`sbom-old-releases`** scans the stored SBOMs of all releases with the current fault data. It builds no product.

The pipeline uses only functions that are in the free tier, as the GitLab documentation says: the [JUnit report](https://docs.gitlab.com/ci/testing/unit_test_reports/) and the [package registry](https://docs.gitlab.com/user/packages/generic_packages/). It does not use the [CycloneDX report](https://docs.gitlab.com/ci/yaml/artifacts_reports/#artifactsreportscyclonedx), because this report needs the Ultimate tier.

---

## Before you start

1. Do the [procedure for a different project](sbom.md#use-in-a-different-project) up to the step for GitLab. The commands must work on your computer.
2. Make sure that each Windows runner has these items:
   - Git, and PowerShell 7 or Windows PowerShell 5.1.
   - A JDK for your Tycho version, for example JDK 21 or later for Tycho 5. The variable `JAVA_HOME` gives its folder, and `java` is in the `PATH`.
   - The import kit and the unpacked generator. Do the steps 1 to 3 of [The first import](sbom-closed-network.md#the-first-import). The user account of the runner must be able to read the two folders.
3. Make sure that your repository has the Maven Wrapper, with Maven 3.9 or later. The pipeline starts `mvnw.cmd` and uses the variable `MAVEN_ARGS`, which older Maven versions do not know.

4. Make sure that the Maven mirror contains the Maven plugins that build the SBOM tool. [By default](https://docs.gitlab.com/ci/runners/configure_runners/#git-clean-flags), the runner deletes all files that Git ignores before a job. Thus each job builds the tool again, and a copy of `sbom.jar` does not stay on the runner.

The pipeline uses its own Maven settings, [`tools/sbom/gitlab/settings.xml`](../tools/sbom/gitlab/settings.xml), which read the addresses from the variables. They replace the file `settings.xml` of the user account of the runner. If your build needs more settings, for example a password, add them to this file.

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

2. If your Windows runners do not have the tag `windows`, write your tag into your `.gitlab-ci.yml` file. GitLab [merges it](https://docs.gitlab.com/ci/yaml/includes/#override-included-configuration-values) with the example, so the example does not change:

   ```yaml
   sbom: { tags: [your-tag] }
   sbom-release: { tags: [your-tag] }
   sbom-old-releases: { tags: [your-tag] }
   ```

3. Put the job that publishes your release into a later stage than `sbom-release`. The example has no `stage`, so its jobs are in the stage `test`. If your own list of `stages` has no `test`, add a `stage` to the three jobs. If a job fails, GitLab [does not start the later stages](https://docs.gitlab.com/ci/yaml/#stages).
4. Make sure that your runner gives the exit code to GitLab. Use the job in [Runners that lose the exit code](#runners-that-lose-the-exit-code).
5. Push the change in a merge request. Make sure that the job `sbom` runs and that the merge request shows the report.
6. Make the first release. Make sure that the package registry of the project contains the package `release-sboms`.
7. Add a schedule for the default branch, for example one time each week. Before the first release, `sbom-old-releases` fails, because there is no SBOM to scan. Each schedule of the project starts `sbom-old-releases`, and the new schedule also starts your other jobs that permit schedules. If you do not want this, add a variable to the schedule and to the `rules`.

**Merge request pipelines.** The job `sbom` runs in a merge request pipeline. If your other jobs run only in branch pipelines, GitLab makes two pipelines for one merge request. In this case, use the same `rules` for all jobs.

**The name of a tag.** The tag is the version of the package. GitLab [accepts](https://gitlab.com/gitlab-org/gitlab/-/blob/master/lib/gitlab/regex/packages.rb) only letters, digits and the characters `_`, `.`, `+` and `-`, and no `..`. For a tag such as `release/1.0`, the job fails when it stores the SBOMs.

---

## The old releases

The report of `sbom-old-releases` gives the version of each product, and not the tag.

**A known fault in an old release fails the job.** Examine the fault for this release. If it can stay, write an entry into the [accepted faults file](sbom.md#accept-a-known-fault) on the default branch.

**Do not delete an entry too early.** The job uses the accepted faults file of the default branch for all releases. After an update of a library, an old release still contains the old library. If you delete the entry, the job reports the fault again. Keep the entry until you no longer support the releases with this library.

**The end of support.** To stop the scan of a release, delete its version of the package `release-sboms` in the package registry.

**A release from before the pipeline** has no stored SBOM, so the job does not scan it.

The job does not give its report to GitLab as a JUnit report. If two tests of one job have the same class and the same name, GitLab [shows only one of them](https://docs.gitlab.com/ci/testing/unit_test_reports/). In the report, the class is the product and the name is the known fault, with no version of the product. Thus GitLab would not show a fault for each release that has it. Read the log of the job, or the file `target/known-faults.xml` in its artifacts.

---

## How the exit code gets to GitLab

The warning works only if the exit code 4 of `scan` gets to GitLab. The documentation of the GitLab Runner [requires a setting](https://docs.gitlab.com/runner/configuration/feature-flags/) for this, `FF_DISABLE_POWERSHELL_STDIN`. The three jobs have this setting. The runner then gives the commands to PowerShell in a file, and not through the standard input. This applies to the shell executor. With containers, the runner always uses the standard input. In our test, the exit code 4 arrived in the two cases.

The [source of the GitLab Runner](https://gitlab.com/gitlab-org/gitlab-runner/-/blob/main/shells/powershell.go) shows how the runner finds the exit code. After each entry of `script`, the runner adds this line:

```powershell
if(!$?) { Exit &{if($LASTEXITCODE) {$LASTEXITCODE} else {1}} }
```

Thus the job ends with the exit code of the program, but only if the program is the last command of its entry. If you change the pipeline, obey these rules:

- Put `scan` into an entry of its own. With one more command after it in the same entry, the job passes.
- In a loop, examine `$LASTEXITCODE` after each program. If not, only the last program of the loop can stop the job.

---

## Runners that lose the exit code

Some runners tell GitLab only that the job failed, and not the exit code of the program. Then a new known fault fails the job `sbom`, and the merge request shows no warning. No fault stays hidden, and the report is complete.

The [hosted Windows runners](https://docs.gitlab.com/ci/runners/hosted_runners/windows/) of GitLab.com are such runners. They give the exit code 1 for each failure, with and without the setting `FF_DISABLE_POWERSHELL_STDIN`. They use the custom executor. This executor gets the exit code only from a [file that its driver writes](https://docs.gitlab.com/runner/executors/custom/#build-failure-exit-code). The [source of the driver](https://gitlab.com/gitlab-org/ci-cd/custom-executor-drivers/autoscaler/-/blob/main/internal/runner/adapter.go) does not write this file.

To examine your own runner, run this job one time. Write the tag of your runner:

```yaml
exit-code-check:
  tags: [windows]
  variables:
    FF_DISABLE_POWERSHELL_STDIN: "true"
  script: cmd /c exit 4
  allow_failure:
    exit_codes: 4
```

- If GitLab shows a warning for the job, the runner gives the exit code to GitLab.
- If GitLab shows the job as failed, the runner loses the exit code. The last line of the log gives the exit code that the runner found.

---

## Tests

We did the test on GitLab.com by hand. No CI job does it again after a change. The CI job `sbom` of this repository does these checks on Windows:

1. It compares the pipeline with the schema of GitLab for pipelines. The program `check-jsonschema` contains this schema.
2. It compares the Maven settings of the example with the settings in [sbom-closed-network.md](sbom-closed-network.md#the-first-import). Only the addresses can be different.
3. It blocks the network. Then the script `.github/verify-windows/gitlab-example.ps1` runs the commands of the three jobs in the same way as the runner. It gives them to PowerShell in a file or through the standard input, with the line from [above](#how-the-exit-code-gets-to-gitlab) after each entry. A small local server is the substitute for the package registry.
4. It calculates from the `rules` which job starts for a merge request, a push, a tag and a schedule. It also makes sure that the files in `artifacts` are there after a job.

The results on 2027-01-01:

| Job | Situation | Shell | Commands | Exit code |
|-----|-----------|-------|----------|-----------|
| `sbom` | The five products have known faults that nobody accepted | Windows PowerShell 5.1 | File | 4 |
| `sbom` | The build fails | Windows PowerShell 5.1 | File | 1 |
| `sbom` | The first product has an unidentified bundle | PowerShell 7 | Standard input | 3 |
| `sbom-release` | A known fault that nobody accepted. The job stored nothing | PowerShell 7 | File | 4 |
| `sbom-release` | The server refuses the SBOMs | Windows PowerShell 5.1 | File | 1 |
| `sbom-release` | Each known fault is an accepted fault. The job stored the SBOMs | Both | File | 0 |
| `sbom-old-releases` | There is no stored release | Windows PowerShell 5.1 | File | 1 |
| `sbom-old-releases` | Two releases, and each known fault is an accepted fault. The job also built the SBOM tool | Windows PowerShell 5.1 | File | 0 |
| `sbom-old-releases` | Two releases with known faults that nobody accepted | Windows PowerShell 5.1 | Standard input | 4 |

Only the first test does the build. The other tests of `sbom` and `sbom-release` use its products. The tests with stored releases run without the products. On the same day, we compared the pipeline with the schema in the source of GitLab and found no error.

**To show that the test finds mistakes,** use the script `.github/verify-windows/gitlab-example-mistakes.ps1`. It puts one mistake at a time into a copy of the pipeline, and the test must fail at the correct check. First, the test must pass without a mistake. CI does not run this script. After a change of the pipeline or of the test, run it on macOS with PowerShell 7:

1. [Make the SBOMs](sbom.md#make-the-sboms) and the [import kit](sbom.md#scan-the-sboms).
2. Run the script in the repository root:

   ```bash
   JAVA_HOME=$(/usr/libexec/java_home -v 21) pwsh .github/verify-windows/gitlab-example-mistakes.ps1
   ```

3. Make sure that the last line shows `0 not found`.

The script uses small substitutes for the Maven Wrapper and for `sbom.bat`, so it does not test a real build or Windows PowerShell 5.1.

**Not tested:**

- A runner of your own with a real GitLab server. This includes the warning on a Windows runner.
- The page of the merge request that shows the new faults. GitLab recognizes an old fault by the [suite, the class and the name](https://gitlab.com/gitlab-org/gitlab/-/blob/master/lib/gitlab/ci/reports/test_case.rb) of the test.
- A GitLab server of your own, and a GitLab server or a Maven mirror with a certificate of your organization.
- A runner that starts the jobs in a container.
