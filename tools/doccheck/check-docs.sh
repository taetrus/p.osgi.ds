#!/bin/bash
# Check the project documentation: ASD-STE100 style, relative links and dated results.
# CI runs this script. Run it locally from any directory: tools/doccheck/check-docs.sh
#
# Checked files: the root docs, docs/*.md, docs/agents/, docs/adr/ and .out-of-scope/. The design records under
# docs/superpowers/ keep their original text, so the STE check skips them.
# Their links are still checked.
set -u
shopt -s nullglob  # GLOSSARY*.md, docs/adr/ and .out-of-scope/ do not always exist

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

STE_FILES=(README.md CLAUDE.md SECURITY.md GLOSSARY*.md docs/*.md docs/agents/*.md docs/adr/*.md .out-of-scope/*.md)
LINK_FILES=("${STE_FILES[@]}" docs/superpowers/*/*.md)

status=0

echo "== ASD-STE100 lint (ste-lint.py, 0 hard violations allowed)"
# The two disabled rules are advisory: they never fail, and their findings hide the ones that do.
python3 -I tools/doccheck/ste-lint.py --disable passive-voice,present-perfect "${STE_FILES[@]}" || status=1

echo
echo "== Relative links and anchors"
python3 -I tools/doccheck/check_links.py "${LINK_FILES[@]}" || status=1

echo
echo "== Dated results (\"On <date>\"), compared with tools/doccheck/dated-results.txt"
count_dated_results() {
    for f in "${STE_FILES[@]}"; do
        case "$f" in docs/adr/*) continue ;; esac  # a decision record has a date
        n=$(grep -oE '[Oo]n 20[0-9]{2}-[0-9]{2}-[0-9]{2}' "$f" | wc -l)
        [ "$n" -eq 0 ] || echo "$((n)) $f"
    done | LC_ALL=C sort -k2
}
if count_dated_results | diff tools/doccheck/dated-results.txt -; then
    echo "No new dated result"
else
    echo "The numbers changed (< expected, > found). Put the result of a run into the pull request, not into a document."
    echo "If you deleted a dated result, or the date is a part of the fact, change dated-results.txt (docs/contributing.md)."
    status=1
fi

exit $status
