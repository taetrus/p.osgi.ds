# Console Log File: Design

Date: 2026-11-29. Status: implemented on 2026-11-29 (pull request #43, merge `2739ea2`). Pull requests #44 and #45 changed it later. Branch: `feat/console-log-file`.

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
   Files that a running instance has open also stay.
3. The environment variable `CONSOLE_LOG_DIR` sets a different directory. The default directory is in `target/`
   for a built product, and each build of the product deletes it.
4. `CONSOLE_LOG=off` starts the application as today.
5. If the script cannot write the file, it prints one warning and starts the application as today.
6. The exit code of the script stays the exit code of Java.
7. On macOS and Linux, only the owner can read the file (`umask 077` for the file only).

These are environment variables, because the scripts send all arguments to the JVM.

## macOS and Linux

`java ... 2>&1 | tee -a -i <file>`, then `exit ${PIPESTATUS[0]}`. With `-i`, `Ctrl+C` does not stop
`tee` before Java ends. `tee` also ignores SIGTERM, SIGHUP and SIGQUIT. It gets a file name without a path, so
`pkill -f <product-id>` does not find it. The final review added these two points.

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

A spike on the CI runner (2026-11-29, `windows-latest`, runs 46280472181 and 46281279094, a small Java program
in place of the product) compared two variants and two ways to copy the bytes:

| Point | Today, no pipe | Copy loop in script code | Copy loop in C# (`Add-Type`) |
|---|---|---|---|
| A prompt shows before the input, and the input reaches Java | Yes | Yes | Yes |
| Exit code 7 of Java reaches the caller | Yes | Yes | Yes |
| `Ctrl+C`: the last lines of Java show (3 tries) | 3 of 3 | 0 of 3 | 3 of 3, also in the file |
| Forced stop of Java: no process stays | Yes | Yes | Yes |
| `äöü` in the console (code page 437; Java 8, 17, 21) | Correct | Not measured | Wrong. Correct with the flags below |

The variants were P (a pipe, and a temporary file for the exit code) and L (PowerShell starts Java).
With C#, both gave the results above. Selected: **P with C#**, as the rule of the plan says.
P also keeps a `^` in an argument. Today's `run.bat` and L lose it. Both lose no other tested character,
but today's `run.bat` and L also lose a `!`.

In a pipe, Java uses the Windows charset and not the code page of the console. Thus `run.bat` reads the code page
with `chcp` and gives it to Java (`stdout.encoding`, `stderr.encoding`, `sun.stdout.encoding`,
`sun.stderr.encoding`), before the arguments of the user. The file then has the code page of the console too.
Java cannot load the charsets 932, 949 and 950 at its start, so these code pages get no flag.

The left side of the pipe is an inner `cmd /v:on`. It replaces the arguments after it parsed the line. A first
version used a block in parentheses, and a `)` in an argument ended the block. Run 46284551176 repeated the points
of the table with the real `run.bat`, and all were correct (`Ctrl+C`: 3 of 3). It did not test the product itself.

## Known effects

- `System.err` and `System.out` go to the same pipe. A redirect of the script can no longer separate them.
- The file of one run has no size limit.
- The file can contain chat text and document text. `SECURITY.md` item 5 gets this fact.

## Verification

- macOS: the two cases above with the real `run.sh`, plus `CONSOLE_LOG=off`, `CONSOLE_LOG_DIR`, a directory
  without write permission, and 7 starts (6 files stay).
- Windows: a new check in `.github/verify-windows/verify.ps1`, in the `runtime` phase. The number `expected` changes to 10, because a second check runs `run_bat_test.ps1`.
- `./mvnw clean verify` and `tools/doccheck/check-docs.sh`.

## Documents

`docs/running.md`, `docs/webconsole-terminal.md` (limits of the export), `docs/troubleshooting.md`,
`docs/build.md`, `SECURITY.md`, `README.md` and `CLAUDE.md`.
