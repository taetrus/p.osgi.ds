@echo off
setlocal enabledelayedexpansion

rem Isolation spike - MASTER app (App-1). Exports ICatalogService on
rem ecftcp://localhost:3289/catalog. Start this FIRST, then run-spike-detail.bat.
rem Multi-frame grid: set SPIKE_FRAMES=N (default 2) to open N tiled windows,
rem e.g. (set SPIKE_FRAMES=3) then run-spike-master.bat. The detail reads N from
rem the master, so set it on the master only.

set "PRODUCT_UID=com.kk.pde.ds.spike.master.product"

set "SCRIPT_DIR=%~dp0"
if "%SCRIPT_DIR:~-1%"=="\" set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"

if exist "%SCRIPT_DIR%\plugins\" (
    set "PRODUCT_DIR=%SCRIPT_DIR%"
) else (
    for %%A in ("%SCRIPT_DIR%\..") do set "BASE_DIR=%%~fA"
    set "PRODUCT_DIR=!BASE_DIR!\target\products\%PRODUCT_UID%\win32\win32\x86_64"
)

for %%f in ("!PRODUCT_DIR!\plugins\org.eclipse.osgi_*.jar") do set OSGI_JAR=%%f

if not defined OSGI_JAR (
    echo ERROR: Could not find org.eclipse.osgi jar in: !PRODUCT_DIR!\plugins\
    echo Hint: run "mvnw.cmd clean verify" from the project root first.
    exit /b 1
)

rem Some bundles need Java 17. On an older Java the framework starts, but these bundles do not resolve.
set "JAVA_SPEC="
for /f "tokens=2 delims== " %%V in ('java -XshowSettings:properties -version 2^>^&1 ^| findstr /l /c:" java.specification.version "') do set "JAVA_SPEC=%%V"
if defined JAVA_SPEC for /f "delims=." %%V in ("!JAVA_SPEC!") do if %%V LSS 17 (
    echo ERROR: This product needs Java 17 or newer. The java on your PATH is Java !JAVA_SPEC!.
    exit /b 1
)

echo Starting spike MASTER (App-1): %OSGI_JAR%
rem Sets CHARSET_FLAGS: the code page of the console.
rem A call doubles each "^" in a quoted path. Thus the call has no path.
cd /d "!SCRIPT_DIR!"
call .\console-charset.bat
cd /d "!PRODUCT_DIR!"
java %CHARSET_FLAGS% %* -jar "%OSGI_JAR%" -configuration configuration -console -consoleLog
