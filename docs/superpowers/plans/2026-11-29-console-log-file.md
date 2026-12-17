# Console Log File Implementation Plan

> **Status:** Implemented on 2026-11-29 (pull request #43, merge `2739ea2`). Pull requests #44 and #45 changed it later. The plan is complete, but nobody updated the checkboxes.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans (selected: native) to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `run.sh` and `run.bat` keep the full console output of each run in a file, so that errors stay available after a crash.

**Architecture:** `run.sh` pipes Java through `tee -i`. `run.bat` uses a new `console-tee.ps1`, which copies bytes to the console and to the file. The Windows form is selected by a spike on the CI runner, before the other work.

**Tech Stack:** bash 3.2 or later, `cmd.exe`, Windows PowerShell 5.1, GitHub Actions. No Java code and no new dependency.

**Spec:** `docs/superpowers/specs/2026-11-29-console-log-file-design.md`

## Global Constraints

- Only the main product: `run.sh`, `run.bat`. The ECF, spike and fat JAR scripts do not change.
- File: `logs/console-<yyyyMMdd-HHmmss>.log` in the product directory. Before a start, the newest 5 files of exactly this name form stay. The script deletes the older ones and touches no other file.
- `CONSOLE_LOG_DIR`: a different directory. A relative path is relative to the directory of the caller.
- `CONSOLE_LOG=off`: the start of today, with no pipe.
- Cannot write: one line `WARNING: cannot write the console log in <dir>` on stderr, then the start of today.
- The exit code of the script is the exit code of Java.
- The file mode on macOS and Linux is 600. The umask of Java does not change.
- The scripts send all arguments to the JVM, unchanged, before `-jar`.
- `.bat` and `.ps1` run on Windows PowerShell 5.1. The `.ps1` is ASCII.
- Base: `main` with #42. Rebase this branch after the merge of #42, because both change `distribution/pom.xml`, `build.yml` and `docs/build.md`.
- Documents follow ASD-STE100. `tools/doccheck/check-docs.sh` exits 0. Commits end with the attribution lines.

## Review Focus

- An argument with a space or a quote (`"-Drag.docs.dir=/my docs"`): it reaches the JVM as one argument. Test in Task 2, check in Task 3.
- A product directory or `CONSOLE_LOG_DIR` with a space: the file is written there. Test in Task 2.
- Two starts in the same second: no output is lost (`tee -a`). Test in Task 2.
- Other files in the log directory, for example `console-notes.log`: they stay. Test in Task 2.
- A full disk: the application continues and the console still shows the output. Not tested. The document says so.

---

### Task 1: Windows spike (throwaway, decides the form of Task 3)

**Files:** a temporary workflow `.github/workflows/spike-console-tee.yml` and `spike/` on the branch `spike/console-tee`, started by `on: push` for this branch only. Nothing of it goes to `main`.

**Produces:** the selected variant, with the results in the spec.

- [ ] **Step 1:** Write the two variants, with a small Java program in place of the product. The program prints a text with no line end, waits 2 s, reads one line from its input, prints `äöü` and the line, prints one line to `System.err`, and exits with 7.
  - Variant P (preferred): `run.bat` pipes Java into `console-tee.ps1`. The left side of the pipe writes the exit code of Java to a temporary file, and `run.bat` returns it.
  - Variant L: `run.bat` puts the command line in an environment variable and starts `console-tee.ps1`. The script starts `cmd /c <command> 2>&1` with inherited input and redirected output, copies the bytes, and returns the exit code.
- [ ] **Step 2:** Push the branch and read the run. Check for each variant:
  1. The text with no line end is in the output before the input is sent.
  2. The input line reaches Java.
  3. The exit code is 7.
  4. The bytes of `äöü` are the same with and without the pipe, on Java 8, 17 and 21.
  5. After `Ctrl+C` (`GenerateConsoleCtrlEvent` to a new process group with its own console), no process remains, and the file has the last line.
  6. After a forced stop of `java.exe`, no `powershell.exe` or `cmd.exe` remains after 10 s, and the file has the last line.
- [ ] **Step 3:** Select the first variant that passes 1, 2, 3, 5 and 6. If only point 4 fails, set `stdout.encoding` and `stderr.encoding` (Java 19 and later) or `sun.stdout.encoding` and `sun.stderr.encoding` from the active code page, and run again. **If no variant passes, stop and report.**
- [ ] **Step 4:** Write the results in the Windows section of the spec. Delete the branch `spike/console-tee`, local and remote. Commit: `docs(spec): record the Windows console spike`.

### Task 2: `run.sh`

**Files:** Modify `distribution/scripts/run.sh` (last lines). Create `distribution/scripts_test/run_sh_test.sh`. Modify `.github/workflows/build.yml` (job `build`, one step).

**Interfaces:** Produces the behavior of the Global Constraints, which Task 3 repeats on Windows.

- [ ] **Step 1:** Write `run_sh_test.sh`. It makes a temporary product directory with a space in its name (`plugins/org.eclipse.osgi_1.jar`, a copy of `run.sh`), and puts a fake `java` first on `PATH`. The fake prints each argument as `ARG[<arg>]`, prints `OUT` to stdout and `ERR` to stderr, prints its umask, and exits with 7. The tests, each with `PASS` or `FAIL` and a final exit code:
  - `writes_out_and_err`: one file that matches `logs/console-[0-9]{8}-[0-9]{6}.log`, with `OUT` and `ERR`. Stdout also has both.
  - `keeps_exit_code`: the exit code is 7.
  - `keeps_arguments`: `run.sh "-Da=b c" '-Dq="x"'` gives `ARG[-Da=b c]` and `ARG[-Dq="x"]`, before `ARG[-jar]`.
  - `keeps_five_old_files`: with 7 old files and `console-notes.log`, 6 files of the name form and `console-notes.log` remain. The 2 oldest are gone.
  - `same_second`: with a fake `date` that always gives the same time, two starts give one file with two `OUT` lines.
  - `log_dir`: `CONSOLE_LOG_DIR="my logs"` from a different directory writes to `<that directory>/my logs`.
  - `off`: with `CONSOLE_LOG=off` there is no `logs/`. `ERR` is on stderr. The exit code is 7.
  - `cannot_write`: a regular file in place of `logs` gives exactly one warning line on stderr, the output of Java, and the exit code 7.
  - `owner_only`: the mode of the file is 600, and the umask that the fake prints is the umask of the caller.
- [ ] **Step 2:** Run `bash distribution/scripts_test/run_sh_test.sh`. Expected: `keeps_arguments`, `off` and possibly `keeps_exit_code` pass. The other tests fail because no file exists.
- [ ] **Step 3:** Change `run.sh`. Resolve `CONSOLE_LOG_DIR` before the `cd`. Make the file with `(umask 077; : >> "$LOG_FILE")`. Start with `java ... 2>&1 | tee -a -i "$LOG_FILE"`, then `exit "${PIPESTATUS[0]}"`.
- [ ] **Step 4:** Run the test again. Expected: all 9 pass.
- [ ] **Step 5:** Run the real product on a pseudo terminal, as in the trial of the spec. Send `echo TYPED-MARK`, then `kill -9`. Expected: exit 137, the mark is in the file. Repeat with `Ctrl+C`. Expected: exit 130.
- [ ] **Step 6:** Add a step to the job `build`: `bash distribution/scripts_test/run_sh_test.sh`. This is the Linux test. Commit: `feat(scripts): keep the console output of run.sh in a file`.

### Task 3: `run.bat` and `console-tee.ps1`

**Files:** Modify `distribution/scripts/run.bat`. Create `distribution/scripts/console-tee.ps1`. Modify `distribution/pom.xml` (copy into `win32/win32/x86_64`), `.gitattributes` (`*.ps1 text eol=crlf`), `.github/verify-windows/verify.ps1`, `.github/workflows/build.yml` (`expected` of `runtime`: 8 to 9).

**Interfaces:** Consumes the variant of Task 1. Produces check `V25-console-log-file`.

- [ ] **Step 1:** Add check `V25-console-log-file` to the `runtime` phase, after V24 and before `Stop-AllJava`. It passes when the newest `console-*.log` in `distribution\target\products\com.kk.pde.ds.product\win32\win32\x86_64\logs` contains `App.start()`, and its name matches `^console-\d{8}-\d{6}\.log$`. Open the file with `ReadWrite` sharing, as `Read-Log` does. Set `expected` to 9.
- [ ] **Step 2:** Push and open a **draft** pull request. Expected: V25 fails, the other 20 + 1 results do not change.
- [ ] **Step 3:** Write `console-tee.ps1` and change `run.bat` as Task 1 selected. Open the file with `FileShare.ReadWrite`, read blocks of bytes, write each block to both targets and flush both. The script in the source tree uses `%~dp0console-tee.ps1`, the product uses the copy next to `run.bat`.
- [ ] **Step 4:** Add the copy to `distribution/pom.xml`. Run `./mvnw clean package -DskipTests`. Expected: the file is in the Windows product and in its zip.
- [ ] **Step 5:** Push. Expected: 4 + 7 + 9 + 2 = 22 checks pass, V20 to V24 included, and the job does not hang. Commit: `feat(scripts): keep the console output of run.bat in a file`.

### Task 4: Documents

**Files:** `docs/running.md` (section "Console log file" after "Logging", script steps, product trees), `docs/webconsole-terminal.md` (limits of the export), `docs/troubleshooting.md`, `docs/build.md` (tasks of the antrun step, 22 checks, 9 in `runtime`, structure), `SECURITY.md` (item 5), `README.md`, `CLAUDE.md` (run section, 22 commands, specs and plans lists).

- [ ] **Step 1:** Update each file. State as "not tested": a full disk, and each Windows point that Task 1 could not check.
- [ ] **Step 2:** Run `git grep -n "21 Windows\|21 checks"`. Expected: no old number remains in the documents that describe the current state.
- [ ] **Step 3:** Run `tools/doccheck/check-docs.sh` and `./mvnw clean verify`. Expected: both exit 0. Commit: `docs(running): describe the console log file`.
- [ ] **Step 4:** Final review by a fresh reviewer, one fix pass, then update the pull request and mark it ready.
