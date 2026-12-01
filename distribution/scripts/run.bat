@echo off
setlocal disabledelayedexpansion

rem Console log file: CONSOLE_LOG_DIR sets the directory (relative to the directory of the caller).
rem CONSOLE_LOG=off starts without the file. This block is before enabledelayedexpansion, which
rem removes each "!" from a value. Quotes in the value are not part of the path.
set "CONSOLE_TEE_DIR="
if not defined CONSOLE_LOG_DIR goto log_dir_done
set "CONSOLE_TEE_DIR=%CONSOLE_LOG_DIR:"=%"
for %%A in ("%CONSOLE_TEE_DIR%") do set "CONSOLE_TEE_DIR=%%~fA"
:log_dir_done

setlocal enabledelayedexpansion

set "SCRIPT_DIR=%~dp0"
rem Remove trailing backslash
if "%SCRIPT_DIR:~-1%"=="\" set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"

rem Detect if we're inside a product directory (plugins\ sits next to us)
rem or in the source tree (distribution\scripts\)
if exist "%SCRIPT_DIR%\plugins\" (
    set "PRODUCT_DIR=%SCRIPT_DIR%"
) else (
    rem Running from source — navigate to the built product for Windows
    for %%A in ("%SCRIPT_DIR%\..") do set "BASE_DIR=%%~fA"
    set "PRODUCT_DIR=!BASE_DIR!\target\products\com.kk.pde.ds.product\win32\win32\x86_64"
)

rem Find the OSGi framework jar (wildcard avoids hardcoding the version)
for %%f in ("!PRODUCT_DIR!\plugins\org.eclipse.osgi_*.jar") do set OSGI_JAR=%%f

if not defined OSGI_JAR (
    echo ERROR: Could not find org.eclipse.osgi jar in: !PRODUCT_DIR!\plugins\
    echo Hint: run "mvn clean verify" from the project root first.
    exit /b 1
)

if not defined CONSOLE_TEE_DIR set "CONSOLE_TEE_DIR=!PRODUCT_DIR!\logs"

echo Starting OSGi framework: !OSGI_JAR!
cd /d "!PRODUCT_DIR!"
rem Airgapped safety: forbid external DTD/schema/stylesheet fetching during XML parsing.
set "OFFLINE_XML=-Djavax.xml.accessExternalDTD= -Djavax.xml.accessExternalSchema= -Djavax.xml.accessExternalStylesheet="
rem %* carries caller -D flags (e.g. -Dopenrouter.api.key, -Drag.docs.dir); they must precede
rem -jar to reach the JVM as system properties. Equinox launcher args stay after the jar.

rem In a pipe, Java does not use the code page of the console. Give it to Java. Logback reads
rem sun.stdout.encoding, which Java 19+ does not set, so this is necessary without the file too.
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

rem Without spaces: "set CONSOLE_LOG=off && run.bat" gives a space at the end of the value.
if defined CONSOLE_LOG if /i "!CONSOLE_LOG: =!"=="off" goto direct

rem The prepare step prints the name of the file and a unique ID for the file of the exit code.
set "TEE_SCRIPT=%SCRIPT_DIR%\console-tee.ps1"
set "LOG_NAME="
for /f "tokens=1,2" %%N in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%TEE_SCRIPT%" -Prepare 2^>nul ^<nul') do (
    set "LOG_NAME=%%N"
    set "CODE_FILE=!TEMP!\console-tee-%%O.tmp"
)
if not defined LOG_NAME (
    echo WARNING: cannot write the console log in !CONSOLE_TEE_DIR! 1>&2
    goto direct
)
set "CONSOLE_TEE_FILE=!CONSOLE_TEE_DIR!\!LOG_NAME!"
echo Console log file: !CONSOLE_TEE_FILE!

rem A pipe gives the exit code of its last command. The temporary file keeps the exit code of Java.
rem The inner cmd replaces each variable after it parsed the line. Thus a character such as ")" in an
rem argument has no special meaning. Here the replacement is off, so the inner cmd gets the names.
rem RUN_ARGS is never empty: cmd keeps the text of a name that has no value.
set RUN_ARGS=%CHARSET_FLAGS% %OFFLINE_XML% %*
setlocal disabledelayedexpansion
cmd /d /s /v:on /c "java !RUN_ARGS! -jar "!OSGI_JAR!" -configuration configuration -console -consoleLog 2>&1 & >"!CODE_FILE!" echo !errorlevel!" | powershell -NoProfile -ExecutionPolicy Bypass -File "%TEE_SCRIPT%"
set "JAVA_CODE=1"
if exist "%CODE_FILE%" (
    set /p JAVA_CODE=<"%CODE_FILE%"
    del "%CODE_FILE%"
)
exit /b %JAVA_CODE%

:direct
java %CHARSET_FLAGS% %OFFLINE_XML% %* -jar "%OSGI_JAR%" -configuration configuration -console -consoleLog
