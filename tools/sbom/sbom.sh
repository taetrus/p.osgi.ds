#!/bin/sh
# Runs the SBOM tool, building it on first use with the Maven Wrapper of this repository (needs JDK 17+).
# After changing the tool's sources, rebuild with: ./mvnw -q -f tools/sbom package
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/target/sbom.jar"
if [ ! -f "$JAR" ]; then
    "$DIR/../../mvnw" -q -f "$DIR/pom.xml" -DskipTests package || exit 1
fi
exec java -jar "$JAR" "$@"
