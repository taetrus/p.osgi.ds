@echo off
rem The launcher of the ECF and spike products. The scripts run-ecf-*.bat and run-spike-*.bat call it.
rem The script sets PRODUCT_UID, PRODUCT_LABEL, MIN_JAVA and RUN_ARGS (the arguments of the user) before.
rem It also goes to its own directory, because the call has no path: a call doubles each "^" in a quoted path.
setlocal disabledelayedexpansion

set "SCRIPT_DIR=%~dp0"
set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"

rem Detect if we're inside a product directory (plugins\ sits next to us)
rem or in the source tree (distribution\scripts\)
if exist "%SCRIPT_DIR%\plugins\" (
    set "PRODUCT_DIR=%SCRIPT_DIR%"
) else (
    for %%A in ("%SCRIPT_DIR%\..") do set "PRODUCT_DIR=%%~fA\target\products\%PRODUCT_UID%\win32\win32\x86_64"
)

set "OSGI_JAR="
for %%f in ("%PRODUCT_DIR%\plugins\org.eclipse.osgi_*.jar") do set "OSGI_JAR=%%f"

rem From here, each path and argument comes from a variable with "!". cmd does not examine such a value
rem again, so its special characters stay.
setlocal enabledelayedexpansion

if not defined OSGI_JAR (
    echo ERROR: Could not find org.eclipse.osgi jar in: !PRODUCT_DIR!\plugins\
    echo Hint: run "mvnw.cmd clean verify" from the project root first.
    exit /b 1
)

rem On a Java that is too old the framework starts, but some bundles do not resolve.
rem Java 8 gives "1.8", Java 9 and newer give "9", "17". An unknown version does not stop the start.
set "JAVA_SPEC="
for /f "tokens=2 delims== " %%V in ('java -XshowSettings:properties -version 2^>^&1 ^| findstr /l /c:" java.specification.version "') do set "JAVA_SPEC=%%V"
set "JAVA_MAJOR=!JAVA_SPEC!"
if defined JAVA_SPEC if "!JAVA_SPEC:~0,2!"=="1." set "JAVA_MAJOR=!JAVA_SPEC:~2!"
if defined JAVA_SPEC if !JAVA_MAJOR! LSS !MIN_JAVA! (
    echo ERROR: This product needs Java !MIN_JAVA! or newer. The java on your PATH is Java !JAVA_SPEC!.
    exit /b 1
)

echo Starting !PRODUCT_LABEL!: !OSGI_JAR!
rem Sets CHARSET_FLAGS: the code page of the console.
call .\console-charset.bat
cd /d "!PRODUCT_DIR!"
java !CHARSET_FLAGS! !RUN_ARGS! -jar "!OSGI_JAR!" -configuration configuration -console -consoleLog
