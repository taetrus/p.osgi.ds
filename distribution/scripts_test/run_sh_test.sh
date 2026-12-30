#!/bin/bash
# Tests the console log file of run.sh, the Java check of the ECF and spike scripts, and the system check of all shell scripts,
# with a fake java. No build and no product is necessary. The scripts run on macOS only, and so do these tests.
# Run: bash distribution/scripts_test/run_sh_test.sh
SCRIPTS="$(cd "$(dirname "$0")/../scripts" && pwd)"
RUN_SH="$SCRIPTS/run.sh"
NAME='^console-[0-9]{8}-[0-9]{6}\.log$'
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
FAILED=0
unset CONSOLE_LOG CONSOLE_LOG_DIR

# A new product directory (with a space in its name) and a fake java, in a new sandbox.
new_case() {
    BOX="$TMP/$1"
    PRODUCT="$BOX/my product"
    LOGS="$PRODUCT/logs"
    mkdir -p "$PRODUCT/plugins" "$BOX/bin"
    : > "$PRODUCT/plugins/org.eclipse.osgi_1.jar"
    cp "$RUN_SH" "$PRODUCT/run.sh"
    cat > "$BOX/bin/java" <<'JAVA'
#!/bin/bash
for a in "$@"; do echo "ARG[$a]"; done
echo OUT
echo ERR >&2
echo "UMASK[$(umask)]"
exit 7
JAVA
    chmod +x "$BOX/bin/java"
}

# Runs the script. Sets CODE, and the files $BOX/out and $BOX/err.
start() {
    PATH="$BOX/bin:$PATH" bash "$PRODUCT/run.sh" "$@" > "$BOX/out" 2> "$BOX/err" < /dev/null
    CODE=$?
}

check() {
    if eval "$2"; then
        echo "PASS $1"
    else
        echo "FAIL $1: $2"
        FAILED=1
    fi
}

logs() { ls "${1:-$LOGS}" 2>/dev/null | grep -E "$NAME"; }
count() { logs "$@" | wc -l | tr -d ' '; }
content() { cat "$LOGS"/console-*.log 2>/dev/null; }
mode() { /usr/bin/stat -f %Lp "$1"; }

new_case writes_out_and_err; start
check writes_out_and_err '[ "$(count)" = 1 ] && content | grep -qx OUT && content | grep -qx ERR && grep -qx OUT "$BOX/out" && grep -qx ERR "$BOX/out"'

new_case keeps_exit_code; start
check keeps_exit_code '[ $CODE = 7 ] && [ "$(count)" = 1 ]'

new_case keeps_arguments; start "-Da=b c" '-Dq="x"'
check keeps_arguments '[ "$(grep -E "^ARG\[(-Da|-Dq|-jar)" "$BOX/out" | tr "\n" "|")" = "ARG[-Da=b c]|ARG[-Dq=\"x\"]|ARG[-jar]|" ]'

new_case keeps_five_old_files; mkdir -p "$LOGS"
for i in 1 2 3 4 5 6 7; do : > "$LOGS/console-2020010$i-000000.log"; done
: > "$LOGS/console-notes.log"; start
check keeps_five_old_files '[ "$(count)" = 6 ] && [ -f "$LOGS/console-notes.log" ] && [ ! -e "$LOGS/console-20200102-000000.log" ] && [ -f "$LOGS/console-20200103-000000.log" ]'

new_case same_second
printf '#!/bin/bash\necho 20260101-120000\n' > "$BOX/bin/date"; chmod +x "$BOX/bin/date"; start; start
check same_second '[ "$(count)" = 1 ] && [ "$(content | grep -cx OUT)" = 2 ]'

new_case log_dir; mkdir "$BOX/caller"
( cd "$BOX/caller" && export CONSOLE_LOG_DIR="my logs" && start )
check log_dir '[ "$(count "$BOX/caller/my logs")" = 1 ] && [ ! -e "$LOGS" ]'

# "pkill -f <product-id>" (docs/running.md) must stop Java, not tee. Thus the command line of tee
# must not contain the product path. The fake java looks at the running processes.
new_case tee_has_no_path
sed -i.bak 's#^exit 7$#sleep 1; ps -A -o args= | grep -E "^(/[^ ]*/)?tee -a -i" | sed "s/^/TEE:/"; exit 7#' "$BOX/bin/java"
start
check tee_has_no_path 'grep -q "^TEE:.*console-" "$BOX/out" && ! grep -q "^TEE:.*tee_has_no_path/my product" "$BOX/out"'

new_case off; export CONSOLE_LOG=off; start; unset CONSOLE_LOG
check off '[ ! -e "$LOGS" ] && grep -qx ERR "$BOX/err" && [ $CODE = 7 ]'

new_case cannot_write; : > "$LOGS"; start
check cannot_write '[ "$(grep -c "^WARNING: cannot write the console log in $LOGS\$" "$BOX/err")" = 1 ] && [ "$(wc -l < "$BOX/err" | tr -d " ")" = 2 ] && grep -qx OUT "$BOX/out" && [ $CODE = 7 ]'

new_case owner_only; start
check owner_only '[ "$(count)" = 1 ] && [ "$(mode "$LOGS/$(logs)")" = 600 ] && grep -qx "UMASK\[$(umask)\]" "$BOX/out"'

# The mode of a new directory follows the umask of the caller. Only the file is private.
new_case directory_mode; ( umask 022; export CONSOLE_LOG_DIR="$BOX/a/b"; start )
check directory_mode '[ "$(count "$BOX/a/b")" = 1 ] && [ "$(mode "$BOX/a")" = 755 ] && [ "$(mode "$BOX/a/b")" = 755 ]'

# Typed input reaches Java, and a prompt without a line end shows before the input comes.
new_case typed_input
cat > "$BOX/bin/java" <<'JAVA'
#!/bin/bash
printf 'PROMPT>'
read -r line
echo "GOT[$line]"
exit 7
JAVA
mkfifo "$BOX/in"
( PATH="$BOX/bin:$PATH" bash "$PRODUCT/run.sh" < "$BOX/in" > "$BOX/out" 2> "$BOX/err"; echo $? > "$BOX/code" ) &
exec 8> "$BOX/in"
for i in 1 2 3 4 5 6 7 8 9 10; do grep -q 'PROMPT>' "$BOX/out" 2>/dev/null && break; sleep 0.3; done
grep -q 'PROMPT>' "$BOX/out" && content | grep -q 'PROMPT>' && EARLY=1 || EARLY=0
( echo hello >&8 ) 2>/dev/null # in a subshell: without a reader, SIGPIPE ends only the subshell
exec 8>&-
wait
check typed_input '[ $EARLY = 1 ] && grep -q "GOT\[hello\]" "$BOX/out" && content | grep -q "GOT\[hello\]" && [ "$(cat "$BOX/code")" = 7 ]'

# "sh run.sh" with a sh that is not bash. macOS has dash as /bin/dash.
if command -v dash > /dev/null; then
    new_case other_shell
    PATH="$BOX/bin:$PATH" dash "$PRODUCT/run.sh" "-Da=b c" > "$BOX/out" 2> "$BOX/err" < /dev/null
    CODE=$?
    check other_shell '[ $CODE = 7 ] && grep -qx "ARG\[-Da=b c\]" "$BOX/out" && content | grep -qx OUT && ! grep -qi "bad substitution" "$BOX/err"'
fi

# A signal to the whole process group (a service stop, a closed terminal, Ctrl+\ for a thread dump)
# must not stop tee before Java ends. The fake java prints a last line after the signal.
for sig in TERM HUP QUIT; do
    new_case "signal_$sig"
    cat > "$BOX/bin/java" <<'JAVA'
#!/bin/bash
trap 'GOT=1' TERM HUP QUIT
echo READY
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30; do
    sleep 0.2
    if [ -n "$GOT" ]; then sleep 1; echo LAST; exit 0; fi
done
JAVA
    set -m
    start > /dev/null 2>&1 &
    JOB=$!
    set +m
    for i in 1 2 3 4 5 6 7 8 9 10; do content | grep -q READY && break; sleep 0.3; done
    kill -$sig -- -$JOB
    sleep 3
    wait $JOB 2>/dev/null
    check "signal_$sig" 'content | grep -qx LAST && grep -qx LAST "$BOX/out"'
done

# The file of a running instance stays, although newer starts make it the oldest one.
new_case keeps_open_file; mkdir -p "$LOGS"
for i in 1 2 3 4 5 6 7; do : > "$LOGS/console-2020010$i-000000.log"; done
exec 9>> "$LOGS/console-20200101-000000.log"
start
exec 9>&-
check keeps_open_file '[ -f "$LOGS/console-20200101-000000.log" ] && [ ! -e "$LOGS/console-20200102-000000.log" ]'

# The scripts of the ECF and spike products. FAKE_SPEC is the version that the fake java shows.
JAR='plugins/org.eclipse.osgi_1.jar'
TREE='macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse'

# A sandbox with a fake java that shows its version, its working directory and its arguments.
# The scripts are in a product folder (with spaces and a caret in its name) and in a source tree.
new_product_case() {
    new_case "$1"
    mv "$PRODUCT" "$BOX/my ^ product"
    PRODUCT="$BOX/my ^ product"
    SOURCE="$BOX/my ^ source/distribution"
    mkdir -p "$SOURCE/scripts"
    cp "$SCRIPTS"/*.sh "$PRODUCT"
    cp "$SCRIPTS"/*.sh "$SOURCE/scripts"
    cat > "$BOX/bin/java" <<'JAVA'
#!/bin/bash
if [ "$1" = "-XshowSettings:properties" ]; then
    [ -n "$FAKE_SPEC" ] && printf 'Property settings:\n    java.specification.version = %s\n    java.vm.specification.version = 99\n' "$FAKE_SPEC" >&2
    exit 0
fi
echo "DIR[$PWD]"
for a in "$@"; do echo "ARG[$a]"; done
exit 7
JAVA
}

# Runs the script $2 on Java $1. Sets CODE, and the files $BOX/out and $BOX/err.
start_on() {
    local spec="$1" script="$2"; shift 2
    FAKE_SPEC="$spec" PATH="$BOX/bin:$PATH" bash "$script" "$@" > "$BOX/out" 2> "$BOX/err" < /dev/null
    CODE=$?
}

# The full output of a start: the label $1, the product folder $2 and the arguments of the caller.
started() {
    local label="$1" dir="$2"; shift 2
    printf '%s\n' "Starting $label: $dir/$JAR" "DIR[$dir]"
    printf 'ARG[%s]\n' "$@" -jar "$dir/$JAR" -configuration configuration -console -consoleLog
}

# Each script starts its own product with its own label, and has its own minimum Java version.
new_product_case named_scripts
while IFS='|' read -r n uid label java too_old; do
    BUILT="$SOURCE/target/products/$uid/$TREE"
    mkdir -p "$BUILT/plugins"; : > "$BUILT/$JAR"
    start_on "$java" "$PRODUCT/run-$n.sh" "-Da=b c"
    check "${n}_product_folder" '[ $CODE = 7 ] && [ "$(cat "$BOX/out")" = "$(started "$label" "$PRODUCT" "-Da=b c")" ] && [ ! -s "$BOX/err" ]'
    start_on "$java" "$SOURCE/scripts/run-$n.sh" "-Da=b c"
    check "${n}_source_tree" '[ $CODE = 7 ] && [ "$(cat "$BOX/out")" = "$(started "$label" "$BUILT" "-Da=b c")" ] && [ ! -s "$BOX/err" ]'
    start_on "$too_old" "$PRODUCT/run-$n.sh"
    check "${n}_java_$too_old" '[ $CODE = 1 ] && [ "$(cat "$BOX/out")" = "ERROR: This product needs Java $java or newer. The java on your PATH is Java $too_old." ]'
done <<'END'
ecf-host|com.kk.pde.ds.ecf.host.product|ECF HOST|17|16
ecf-consumer|com.kk.pde.ds.ecf.consumer.product|ECF CONSUMER|17|16
spike-master|com.kk.pde.ds.spike.master.product|spike MASTER (App-1)|17|16
spike-detail|com.kk.pde.ds.spike.detail.product|spike DETAIL (App-2)|17|16
END

# The Java check of launch-product.sh, with a script that is not one of the four.
new_product_case java_check
for java in 8 17; do
    printf '%s\n' 'PRODUCT_UID="test.product"' 'PRODUCT_LABEL="TEST"' "MIN_JAVA=$java" '. "$(dirname "$0")/launch-product.sh"' > "$PRODUCT/run-test-$java.sh"
done
while read -r java result specs; do
    for v in $specs; do
        [ "$v" = none ] && v=''
        start_on "$v" "$PRODUCT/run-test-$java.sh"
        if [ "$result" = stops ]; then
            check "java_check_${java}_stops_$v" '[ $CODE = 1 ] && [ "$(cat "$BOX/out")" = "ERROR: This product needs Java $java or newer. The java on your PATH is Java $v." ]'
        else
            check "java_check_${java}_starts_${v:-unknown}" '[ $CODE = 7 ] && [ "$(cat "$BOX/out")" = "$(started TEST "$PRODUCT")" ] && [ ! -s "$BOX/err" ]'
        fi
    done
done <<'END'
17 stops 1.8 9 11 16
17 starts 17 21 100 none
8 stops 1.7
8 starts 1.8 9 17
END

# Each argument reaches Java unchanged. This is also so with a sh that is not bash.
new_product_case product_arguments
ARGS=("-Da=b c" '-Dq="x  y"' '-Dc=x^y' '-Ds=*' '-Dd=$HOME\' "-Di='" '-De=' '')
start_on 21 "$PRODUCT/run-ecf-host.sh" "${ARGS[@]}"
check product_arguments '[ $CODE = 7 ] && [ "$(cat "$BOX/out")" = "$(started "ECF HOST" "$PRODUCT" "${ARGS[@]}")" ]'
if command -v dash > /dev/null; then
    FAKE_SPEC=21 PATH="$BOX/bin:$PATH" dash "$PRODUCT/run-ecf-host.sh" "${ARGS[@]}" > "$BOX/out" 2> "$BOX/err" < /dev/null
    CODE=$?
    check product_other_shell '[ $CODE = 7 ] && [ "$(cat "$BOX/out")" = "$(started "ECF HOST" "$PRODUCT" "${ARGS[@]}")" ] && [ ! -s "$BOX/err" ]'
fi

# Without the framework, the script tells the folder and the build command.
new_product_case no_framework
rm "$PRODUCT/$JAR"
HINT="Hint: run './mvnw clean verify' from the project root first."
start_on 21 "$PRODUCT/run-ecf-host.sh"
check no_framework_product_folder '[ $CODE = 1 ] && [ "$(cat "$BOX/out")" = "ERROR: Could not find org.eclipse.osgi jar in: $PRODUCT/plugins/
$HINT" ]'
start_on 21 "$SOURCE/scripts/run-ecf-host.sh"
check no_framework_source_tree '[ $CODE = 1 ] && [ "$(cat "$BOX/out")" = "ERROR: Could not find org.eclipse.osgi jar in: $SOURCE/target/products/com.kk.pde.ds.ecf.host.product/$TREE/plugins/
$HINT" ]'

# The products are for macOS and Windows. A false uname shows a different system.
# Each shell script must stop before it starts Java, in a product folder and in the source tree.
new_product_case other_system
printf '#!/bin/bash\necho Linux\n' > "$BOX/bin/uname"; chmod +x "$BOX/bin/uname"
for n in run run-ecf-host run-ecf-consumer run-spike-master run-spike-detail; do
    for place in "$PRODUCT" "$SOURCE/scripts"; do
        start_on 21 "$place/$n.sh"
        check "other_system_${n}_${place##*/}" '[ $CODE = 1 ] && [ "$(cat "$BOX/out")" = "ERROR: Unsupported OS (Linux). This script runs on macOS only. On Windows, use $n.bat instead." ]'
    done
done
mkdir -p "$BOX/fatjar/target"; : > "$BOX/fatjar/target/osgi-fatjar.jar"; cp "$SCRIPTS/../../fatjar/run.sh" "$BOX/fatjar"
PATH="$BOX/bin:$PATH" bash "$BOX/fatjar/run.sh" > "$BOX/out" 2> "$BOX/err" < /dev/null
CODE=$?
check other_system_fatjar '[ $CODE = 1 ] && [ "$(cat "$BOX/out")" = "ERROR: Unsupported OS (Linux). This script runs on macOS only. On Windows, start the JAR with java -jar instead." ]'

exit $FAILED
