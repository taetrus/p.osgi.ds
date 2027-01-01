# Contributing

This page gives the rules for a change to this repository. Each rule has a link to the
document with the full details.

## Contents

- [Branches and pull requests](#branches-and-pull-requests)
- [Commit messages](#commit-messages)
- [Build and tests](#build-and-tests)
- [Code rules](#code-rules)
- [Documentation rules](#documentation-rules)
- [Dependency updates](#dependency-updates)

## Branches and pull requests

1. Make a branch from `main`. Use one of these prefixes: `feat/`, `fix/`, `docs/`, `ci/`, `chore/`.
2. Push the branch and open a pull request to `main`.
3. Fill in the pull request template (`.github/pull_request_template.md`): Summary, Verification and Documentation.
4. Wait for CI. A branch protection rule on `main` requires 4 jobs: `build`, `docs`, `pde2tycho-windows` and `windows-docs`.
   The job `sbom` is not required. The job `dependency-submission` runs only after the merge, for the push to `main`.
   The rule needs no review. Force pushes to `main` are blocked. The rule also applies to admins.

CI runs only for a pull request to `main`. If a pull request has a different branch as its base, CI starts after
the base changes to `main` and you push one more commit. A change of the base alone does not start CI.

Details of each CI job: [build.md, Continuous integration](build.md#continuous-integration).

## Commit messages

Use a conventional subject with a scope. Examples:

- `feat(rag): ...`
- `fix(ecf): ...`
- `test(spike): ...`
- `docs(claude): ...`
- `chore(deps): ...`

## Build and tests

Use the Maven Wrapper (`./mvnw`, or `mvnw.cmd` on Windows), not the system `mvn`. On Maven 3.10.2, the full
build fails (see [troubleshooting.md](troubleshooting.md#maven-310-cannot-build-this-repository)).

```bash
./mvnw clean verify          # the full build with both test tiers, as CI runs it
./mvnw -f fatjar clean package   # the fat JAR and the tests of its launcher, after the full build
./mvnw -f tools/pde2tycho verify
./mvnw -f tools/sbom verify
node --test com.kk.pde.ds.webconsole.terminal/res_test/terminal-logic.test.js   # after a change of the Terminal page script
node --test tools/sbom/src/test/js/sbom-page.test.js   # after a change of the SBOM page script
```

- Put tests in the `src_test/` folder of the bundle, never in `src/test/java`. Read [testing.md](testing.md).
  Only `fatjar`, `tools/pde2tycho` and `tools/sbom` use `src/test/java`, because they are plain Maven projects.
- The line editor and the settings rules of the Terminal page have tests for the test runner of Node, in
  `com.kk.pde.ds.webconsole.terminal/res_test/`.
  Read [webconsole-terminal.md](webconsole-terminal.md#tests-of-the-line-editor-and-the-settings).
  The script of the SBOM page also has such tests, in `tools/sbom/src/test/js/`. Read [sbom.md](sbom.md#tests-and-ci).
- For a bug, write a test that fails first. Then change the code until the test passes.
- Do not use `-pl <module> -am`. List the module and its OSGi upstream modules. Read [testing.md](testing.md).

## Code rules

- The DS component XML files in `OSGI-INF/` are hand-written. SCR reads the XML, not the annotations.
  When you change `@Activate`, `@Deactivate` or a `@Reference`, change the XML too. Read [declarative-services.md](declarative-services.md).
- Prefer no new library. The project writes its own JSON, reads Office files as zip files and runs Tesseract
  as a subprocess. Never add a library that needs slf4j 2.x.
- All shipped bundles use Java 8 bytecode.
- **A file that another program reads** (for example a JUnit report, an SBOM, a snapshot or a pipeline): examine it with the
  parser, the source or the schema of that program. Its documentation alone is not sufficient. Example: the
  [source of GitLab](https://gitlab.com/gitlab-org/gitlab/-/blob/master/lib/gitlab/ci/reports/test_case.rb) shows that the
  name of the suite is a part of the identity of a test. Our report had the version of the product in this name, so GitLab
  would show each old fault as a new one.

## Documentation rules

- All documentation is in `docs/`. Only `README.md`, `CLAUDE.md`, `SECURITY.md`, `LICENSE`, `THIRD-PARTY.md`,
  `GLOSSARY.md` and `.out-of-scope/` are in the root. The `mattpocock-skills` plugin makes the last two when it needs them:
  the words of this project and the rejected requests.
- Write in ASD-STE100 Simplified Technical English. For an agent, the skill is `asd-ste100`. The design records in
  `docs/superpowers/` keep their original text, so this rule does not apply to them.
- Update the documentation in the same pull request as the change. Search `README.md`, `CLAUDE.md`, `SECURITY.md`,
  `docs/`, `.claude/skills/` and the comments in the poms and scripts for each name, version, command, property and error
  message that you changed. Example: `git grep -n "4.0.13"`.
- A document describes the behavior. State only facts that a build, a test or a run showed. Mark each other fact as
  "not tested". For a statement about a different product, give a link to its source.
- Put the results of a run into the pull request, not into a document. Write them after the run is complete. Some documents
  have dated results from before this rule. Do not add more of them.
- If you change a documented Windows command, also change its anchor in `.github/verify-windows/verify.ps1`.
- Run `tools/doccheck/check-docs.sh` before you push. It must exit 0. CI runs the same script.
- In the pull request description, list the documents that you updated. If no document needed an update, write the reason.
- When you add a document, add it to the index in `README.md`. In `CLAUDE.md`, add it to the table of topics only if an agent
  needs it before a change of the code.
- Write the number of tests only in [build.md, Statistics](build.md#statistics) and in the table of
  [testing.md](testing.md#d1-test-classes).

## Dependency updates

Dependabot opens pull requests for the GitHub Actions and the Maven poms. It cannot read the target platform
file (`com.kk.pde.ds.target/com.kk.pde.ds.target.target`). Update that file by hand. Read
[build.md, Dependabot](build.md#dependabot).

Dependabot can also open an alert for a library in a product, because CI sends the list of these libraries to GitHub. There is no
pull request for such an alert. Read
[sbom.md, Dependabot alerts for the libraries](sbom.md#dependabot-alerts-for-the-libraries).

A bundle from a different project can contain more libraries. When you change the version of such a bundle, or a browser file
of a different project, the job `sbom` fails until you examine its entry again. Read
[sbom.md, When `finish` asks for a new review](sbom.md#when-finish-asks-for-a-new-review).

The job `sbom` also scans the products for known faults. A known fault that is not an accepted fault gives only a warning. To
accept a fault, write an entry with a reason and a review date. After the merge, dismiss the alerts of this fault on GitHub
([sbom.md, A new alert](sbom.md#a-new-alert)). After an update of a library, delete the entries of the faults
that are gone. Read [sbom.md, Accept a known fault](sbom.md#accept-a-known-fault). After an update of a library, also compare
the report with the report of `main`. Read [sbom.md, Scan the SBOMs](sbom.md#scan-the-sboms).
