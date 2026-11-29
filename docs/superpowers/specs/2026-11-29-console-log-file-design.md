# Console Log File: Design

Date: 2026-11-29. Status: for approval. Branch: `feat/console-log-file`.

## Intent

The Export button of the Terminal page gives the output of the running application only. After a
crash or a restart, the output of the earlier run is gone. The output must stay on disk, so that
you can analyze errors after a crash.

## Goals and limits

- The run scripts write the full console output to a file: `System.out`, `System.err`, Logback,
  Gogo output and the messages of the JVM itself.
- The local console stays interactive. Typed Gogo commands still work.
- After `kill -9` of the JVM, the file has the output until the end.
- Only `run.sh` and `run.bat` change. The ECF products, the spike products, the fat JAR and the
  direct `java -jar` start get no file.
- No new Java code and no new dependency.

## Approaches

| | Approach | Result |
|---|---|---|
| A | A rolling file in `logback.xml` | Not selected. It misses output that does not go through Logback, for example uncaught exceptions. |
| B | The Terminal bundle writes a file | Not selected. It misses messages from before the bundle start and from the JVM. |
| C | The run scripts copy the console output to a file | **Selected by the user.** |

## Behavior

1. Each start makes one new file: `logs/console-<yyyyMMdd-HHmmss>.log` in the product directory.
2. Before the start, the script deletes the oldest files of this name form. The newest 5 stay, plus the new one.
   A new file for each start needs no rename. Thus a second instance does not touch the open file of the first one.
3. The environment variable `CONSOLE_LOG_DIR` sets a different directory. The default directory is in `target/`
   for a built product, and `./mvnw clean` deletes it.
4. `CONSOLE_LOG=off` starts the application as today.
5. If the script cannot write the file, it prints one warning and starts the application as today.
6. The exit code of the script stays the exit code of Java.
7. On macOS and Linux, only the owner can read the file (`umask 077` for the file only).

These are environment variables, because the scripts send all arguments to the JVM.

## macOS and Linux

`java ... 2>&1 | tee -i <file>`, then `exit ${PIPESTATUS[0]}`. With `-i`, `Ctrl+C` does not stop
`tee` before Java ends.

A trial on macOS (2026-11-29, main product, on a pseudo terminal) showed:

| Case | Exit code | File |
|---|---|---|
| Typed command, then `kill -9` of Java | 137 | Contains the output of the command |
| Typed command, then `Ctrl+C` | 130 | Contains the output of the command |

The output had no color sequences, with or without `tee`. Linux is not tested.

## Windows

`cmd.exe` has no `tee`. `Tee-Object` is not suitable: it works on lines, so a prompt without a line
end does not show. Thus a new script `console-tee.ps1` copies the bytes from its input to the console and
to the file. It flushes after each read. `run.bat` starts it in the pipe. `distribution/pom.xml`
copies it into the Windows product.

Windows is not tested. The first task of the plan tests these points on the CI runner. If one
fails, I stop and report.

- The output shows immediately, and a typed command still runs.
- `Ctrl+C` stops the application, and the file keeps the last lines.
- The exit code of Java reaches the caller of `run.bat`.
- Text such as `äöü` stays correct in the console. From Java 18, Java uses a different charset when
  the output is a pipe. `StdCapture` uses the same charset.
- The stop procedure of the harness (`Stop-AllJava`) leaves no process that blocks the job.

## Known effects

- `System.err` and `System.out` go to the same pipe. A redirect of the script can no longer separate them.
- The file of one run has no size limit.
- The file can contain chat text and document text. `SECURITY.md` item 5 gets this fact.

## Verification

- macOS: the two cases above with the real `run.sh`, plus `CONSOLE_LOG=off`, `CONSOLE_LOG_DIR`, a directory
  without write permission, and 7 starts (6 files stay).
- Windows: a new check in `.github/verify-windows/verify.ps1`, in the `runtime` phase. The number `expected` changes to 9.
- `./mvnw clean verify` and `tools/doccheck/check-docs.sh`.

## Documents

`docs/running.md`, `docs/webconsole-terminal.md` (limits of the export), `docs/troubleshooting.md`,
`docs/build.md`, `SECURITY.md`, `README.md` and `CLAUDE.md`.
