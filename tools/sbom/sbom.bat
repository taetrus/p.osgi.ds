@echo off
rem Runs the SBOM tool, building it on first use with the Maven Wrapper of this repository (needs JDK 17+).
rem After changing the tool's sources, rebuild with: mvnw.cmd -q -f tools\sbom package
set "DIR=%~dp0"
set "JAR=%DIR%target\sbom.jar"
if not exist "%JAR%" (
    call "%DIR%..\..\mvnw.cmd" -q -f "%DIR%pom.xml" -DskipTests package || exit /b 1
)
java -jar "%JAR%" %*
