#!/bin/bash
# Run the fat JAR. Build it first when it is missing.
# The builds use the Maven Wrapper. On Maven 3.10, the build of this repository stops at once, and the error names the wrapper. The wrapper pins Maven 3.9.16, the version that CI uses.
set -e

# The products are for macOS and Windows.
if [ "$(uname -s)" != "Darwin" ]; then
    echo "ERROR: Unsupported OS ($(uname -s)). This script runs on macOS only. On Windows, start the JAR with java -jar instead."
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
JAR="$SCRIPT_DIR/target/osgi-fatjar.jar"
MVNW="$REPO_DIR/mvnw"

if [ ! -f "$JAR" ]; then
    # The fat JAR carries the built main product, so build that first.
    if [ ! -d "$REPO_DIR/distribution/target/products/com.kk.pde.ds.product/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse/plugins" ]; then
        echo "Main product not found, building it (tests skipped)..."
        "$MVNW" -q -f "$REPO_DIR/pom.xml" clean package -DskipTests
    fi
    echo "Fat JAR not found, building..."
    "$MVNW" -q -f "$SCRIPT_DIR/pom.xml" clean package -DskipTests
fi

echo "Starting OSGi Fat JAR..."
# "$@" carries -D options. The JVM reads them only before -jar.
exec java "$@" -jar "$JAR"
