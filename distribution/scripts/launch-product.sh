# The launcher of the ECF and spike products. The scripts run-ecf-*.sh and run-spike-*.sh load this
# file with ".", so $0 is the script that the user started and "$@" has the arguments of the user.
# The script sets PRODUCT_UID, PRODUCT_LABEL and MIN_JAVA before.
# A script can also start with "sh", so this file uses only POSIX shell syntax.

# The products are for macOS and Windows.
if [ "$(uname -s)" != "Darwin" ]; then
    echo "ERROR: Unsupported OS ($(uname -s)). This script runs on macOS only. On Windows, use $(basename "$0" .sh).bat instead."
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# Detect if we're inside a product directory (plugins/ sits next to us)
# or in the source tree (distribution/scripts/)
if [ -d "$SCRIPT_DIR/plugins" ]; then
    PRODUCT_DIR="$SCRIPT_DIR"
else
    BASE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
    PRODUCT_DIR="$BASE_DIR/target/products/$PRODUCT_UID/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse"
fi

OSGI_JAR=$(ls "$PRODUCT_DIR/plugins/org.eclipse.osgi_"*.jar 2>/dev/null | head -1)

if [ -z "$OSGI_JAR" ]; then
    echo "ERROR: Could not find org.eclipse.osgi jar in: $PRODUCT_DIR/plugins/"
    echo "Hint: run './mvnw clean verify' from the project root first."
    exit 1
fi

# On a Java that is too old the framework starts, but some bundles do not resolve.
# Java 8 gives "1.8", Java 9 and newer give "9", "17". An unknown version does not stop the start.
JAVA_SPEC="$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.specification\.version = //p')"
if [ -n "$JAVA_SPEC" ] && [ "${JAVA_SPEC#1.}" -lt "$MIN_JAVA" ]; then
    echo "ERROR: This product needs Java $MIN_JAVA or newer. The java on your PATH is Java $JAVA_SPEC."
    exit 1
fi

echo "Starting $PRODUCT_LABEL: $OSGI_JAR"
cd "$PRODUCT_DIR"
java "$@" -jar "$OSGI_JAR" -configuration configuration -console -consoleLog
