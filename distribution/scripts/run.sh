#!/bin/bash

# "sh run.sh": the script needs bash (PIPESTATUS).
if [ -z "$BASH_VERSION" ]; then
    exec bash "$0" "$@"
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# Detect if we're inside a product directory (plugins/ sits next to us)
# or in the source tree (distribution/scripts/)
if [ -d "$SCRIPT_DIR/plugins" ]; then
    PRODUCT_DIR="$SCRIPT_DIR"
else
    # Running from source — navigate to the built product for this OS
    BASE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
    case "$(uname -s)" in
        Darwin)
            PRODUCT_DIR="$BASE_DIR/target/products/com.kk.pde.ds.product/macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse"
            ;;
        Linux)
            PRODUCT_DIR="$BASE_DIR/target/products/com.kk.pde.ds.product/linux/gtk/x86_64"
            ;;
        *)
            echo "ERROR: Unsupported OS. On Windows, use run.bat instead."
            exit 1
            ;;
    esac
fi

# Find the OSGi framework jar (wildcard avoids hardcoding the version)
OSGI_JAR=$(ls "$PRODUCT_DIR/plugins/org.eclipse.osgi_"*.jar 2>/dev/null | head -1)

if [ -z "$OSGI_JAR" ]; then
    echo "ERROR: Could not find org.eclipse.osgi jar in: $PRODUCT_DIR/plugins/"
    echo "Hint: run './mvnw clean verify' from the project root first."
    exit 1
fi

# Console log file: CONSOLE_LOG_DIR sets the directory (relative to the directory of the caller).
# CONSOLE_LOG=off starts without the file.
LOG_DIR="${CONSOLE_LOG_DIR:-$PRODUCT_DIR/logs}"
case "$LOG_DIR" in
    /*) ;;
    *) LOG_DIR="$PWD/$LOG_DIR" ;;
esac

# True if a process has the file open: a running instance still writes to it.
in_use() {
    if [ -d /proc/self/fd ]; then
        ls -l /proc/[0-9]*/fd 2>/dev/null | grep -qF -- "-> $(pwd -P)/$1"
    else
        lsof -- "$1" >/dev/null 2>&1
    fi
}

# Keeps the newest 5 files of earlier starts and each open file, and makes the file of this start.
# Only the owner can read the file. The subshell keeps the umask of the caller for Java.
new_log_file() (
    mkdir -p "$LOG_DIR" && cd "$LOG_DIR" || exit 1
    umask 077
    ls | grep -E '^console-[0-9]{8}-[0-9]{6}\.log$' | sort -r | tail -n +6 | while read -r old; do in_use "$old" || rm -f "$old"; done
    : >> "$1"
)

echo "Starting OSGi framework: $OSGI_JAR"
cd "$PRODUCT_DIR"
# Airgapped safety: forbid any external DTD/schema/stylesheet fetching during XML
# parsing (Tika/PDFBox/POI). Keeps document parsing fully offline.
OFFLINE_XML="-Djavax.xml.accessExternalDTD= -Djavax.xml.accessExternalSchema= -Djavax.xml.accessExternalStylesheet="
# "$@" carries caller -D flags (e.g. -Dopenrouter.api.key, -Drag.docs.dir); they must precede
# -jar to reach the JVM as system properties. Equinox launcher args stay after the jar.
start_java() {
    java $OFFLINE_XML "$@" -jar "$OSGI_JAR" -configuration configuration -console -consoleLog
}

if [ "$CONSOLE_LOG" != "off" ]; then
    LOG_FILE="$LOG_DIR/console-$(date +%Y%m%d-%H%M%S).log"
    if new_log_file "$LOG_FILE" 2>/dev/null; then
        echo "Console log file: $LOG_FILE"
        # A signal to the process group must not stop tee before Java ends (-i is for Ctrl+C).
        # tee gets a file name without a path: "pkill -f <product-id>" must not find it.
        # The exit code is that of Java.
        start_java "$@" 2>&1 | (trap '' HUP QUIT TERM; cd "$LOG_DIR" && exec tee -a -i "${LOG_FILE##*/}")
        exit "${PIPESTATUS[0]}"
    fi
    echo "WARNING: cannot write the console log in $LOG_DIR" >&2
fi
start_java "$@"
