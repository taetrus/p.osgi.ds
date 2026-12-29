@echo off
rem run.bat and launch-product.bat call this file. It sets CHARSET_FLAGS, the Java properties for the code page of the
rem console. The caller needs the variable, so there is no setlocal here. The caller has
rem enabledelayedexpansion.

rem In a pipe, Java does not use the code page of the console. Logback reads sun.stdout.encoding, which
rem Java 19+ does not set. Give the code page to Java.
set "CODE_PAGE="
set "CONSOLE_CHARSET="
for /f "tokens=2 delims=:" %%C in ('chcp') do set "CODE_PAGE=%%C"
if defined CODE_PAGE set "CODE_PAGE=!CODE_PAGE: =!"
if defined CODE_PAGE set "CODE_PAGE=!CODE_PAGE:.=!"
if defined CODE_PAGE set "CONSOLE_CHARSET=cp!CODE_PAGE!"
if "!CODE_PAGE!"=="65001" set "CONSOLE_CHARSET=UTF-8"
rem Java cannot load these charsets at its start. Its default is better than the fallback.
for %%C in (932 949 950) do if "!CODE_PAGE!"=="%%C" set "CONSOLE_CHARSET="
set "CHARSET_FLAGS="
rem Logback and the Terminal page load the charset later, so they can use it.
for %%C in (932 949 950) do if "!CODE_PAGE!"=="%%C" set "CHARSET_FLAGS=-Dconsole.charset=MS%%C"
if defined CONSOLE_CHARSET set "CHARSET_FLAGS=-Dstdout.encoding=!CONSOLE_CHARSET! -Dstderr.encoding=!CONSOLE_CHARSET! -Dsun.stdout.encoding=!CONSOLE_CHARSET! -Dsun.stderr.encoding=!CONSOLE_CHARSET!"
