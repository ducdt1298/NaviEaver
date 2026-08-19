#!/usr/bin/env bash
#
# NaviEaver: the filter / sort panel palette is spread over six files. A typo in any one of them
# is silent at build time - the ColorRegistry lookup just returns null at runtime and the panel
# quietly falls back to a system colour. This checks they still agree:
#
#   1. ThemeConstants.java             - the id constants (the reference set)
#   2. editors.data/plugin.xml         - <colorDefinition> + the LIGHT default values
#   3. ResultSetThemeSettings.java     - the @ThemeColor fields the panel reads
#   4. e4-dark-data-editor.css         - the DARK values
#   5. OSGI-INF/l10n/bundle.properties - label + description for each id
#   6. core/css/e4-dark_dbeaver_prefstyle.css - the two hexes CSS paints the panel with, which
#      must equal the dark registry values for panel.background / drag.handle.background
#
# Run from the repo root:  bash tools/checks/check-filter-panel-palette.sh
set -uo pipefail

cd "$(dirname "$0")/../.." || exit 2

DATA=plugins/org.jkiss.dbeaver.ui.editors.data
CORE=plugins/org.jkiss.dbeaver.core
TC=$DATA/src/org/jkiss/dbeaver/ui/controls/resultset/ThemeConstants.java
RTS=$DATA/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetThemeSettings.java
XML=$DATA/plugin.xml
DARK_CSS=$DATA/css/e4-dark-data-editor.css
NLS=$DATA/OSGI-INF/l10n/bundle.properties
CORE_CSS=$CORE/css/e4-dark_dbeaver_prefstyle.css
PRE=org.jkiss.dbeaver.sql.resultset.

fail=0
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# 1. reference set: the id tails declared in ThemeConstants
grep -o '"\(filter\|toggle\)\.[a-z.]*"' "$TC" | tr -d '"' | sort -u > "$tmp/ref"
count=$(wc -l < "$tmp/ref")
if [ "$count" -eq 0 ]; then
    echo "FAIL: no filter.*/toggle.* constants found in $TC"
    exit 1
fi

compare() { # <label> <file-of-tails>
    if ! diff -q "$tmp/ref" "$2" > /dev/null; then
        echo "FAIL: $1 does not match ThemeConstants:"
        diff "$tmp/ref" "$2" | sed 's/^/    /'
        fail=1
    fi
}

grep -o "id=\"$PRE"'\(filter\|toggle\)\.[a-z.]*"' "$XML" | sed "s/.*$PRE//; s/\"$//" | sort -u > "$tmp/xml"
compare "plugin.xml <colorDefinition> ids" "$tmp/xml"

grep -o "'$PRE"'\(filter\|toggle\)\.[a-z.]*=' "$DARK_CSS" | sed "s/'$PRE//; s/=$//" | sort -u > "$tmp/css"
compare "e4-dark-data-editor.css values" "$tmp/css"

grep -o "colorDefinition\.$PRE"'\(filter\|toggle\)\.[a-z.]*\.label' "$NLS" \
    | sed "s/colorDefinition\.$PRE//; s/\.label$//" | sort -u > "$tmp/nls_label"
compare "bundle.properties .label keys" "$tmp/nls_label"

grep -o "colorDefinition\.$PRE"'\(filter\|toggle\)\.[a-z.]*\.description' "$NLS" \
    | sed "s/colorDefinition\.$PRE//; s/\.description$//" | sort -u > "$tmp/nls_desc"
compare "bundle.properties .description keys" "$tmp/nls_desc"

# 3. every constant must actually be bound to a field the panel reads
: > "$tmp/bound"
while read -r tail; do
    const=$(grep -o "COLOR_[A-Z_]* = RESULTS_PROP_PREFIX + \"$tail\"" "$TC" | cut -d' ' -f1)
    if [ -n "$const" ] && grep -q "@ThemeColor(ThemeConstants\.$const)" "$RTS"; then
        echo "$tail" >> "$tmp/bound"
    fi
done < "$tmp/ref"
sort -u -o "$tmp/bound" "$tmp/bound"
compare "@ThemeColor fields in ResultSetThemeSettings" "$tmp/bound"

# 6. the two hexes the core dark stylesheet paints must equal the dark registry values
check_hex() { # <id tail> <expected hex in core css>
    local rgb hex
    rgb=$(grep -o "'$PRE$1=[0-9,]*'" "$DARK_CSS" | sed "s/'$PRE$1=//; s/'//")
    if [ -z "$rgb" ]; then
        echo "FAIL: $1 has no dark value in $DARK_CSS"; fail=1; return
    fi
    hex=$(printf '#%02x%02x%02x' "${rgb%%,*}" "$(echo "$rgb" | cut -d, -f2)" "${rgb##*,}")
    if ! grep -q "$hex" "$CORE_CSS"; then
        echo "FAIL: $1 is $rgb ($hex) in $DARK_CSS but $hex is absent from $CORE_CSS"
        fail=1
    fi
}
check_hex filter.panel.background
check_hex filter.drag.handle.background

if [ "$fail" -eq 0 ]; then
    echo "OK: filter panel palette consistent across 6 files ($count colours)."
fi
exit $fail
