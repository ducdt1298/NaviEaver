#!/usr/bin/env bash
# Flags files whose diff is *only* whitespace or line endings.
#
# Why this exists: commit 006d7ef0da flipped ConnectionPageDriver.java from CRLF to LF
# with no substantive change. That file is stock upstream code, so the flip bought
# nothing and guaranteed a 424-line conflict on the next upstream merge. It went
# unnoticed because a whitespace-only diff looks exactly like real work in `git log
# --stat`.
#
# Deliberately not solved with a repo-wide `.gitattributes`. The index is already
# mostly LF (7663 files) but carries 643 CRLF stragglers from upstream. A blanket
# `* text=auto` would renormalize those at unpredictable moments, and every one of
# them is an upstream-shared file - so it would trade one rare accident for a steady
# supply of merge conflicts.
#
# Usage:
#   tools/checks/check-whitespace-only-diffs.sh            # staged changes
#   tools/checks/check-whitespace-only-diffs.sh HEAD~1     # against a revision
#   tools/checks/check-whitespace-only-diffs.sh 0ff6da36b4 HEAD
#
# Exits 1 if anything is found, so it can be wired into a hook or a CI step.

set -u

if [ "$#" -eq 0 ]; then
    range=(--cached)
    label="staged changes"
elif [ "$#" -eq 1 ]; then
    range=("$1")
    label="working tree vs $1"
else
    range=("$1" "$2")
    label="$1..$2"
fi

found=0

while read -r added removed path; do
    [ -z "${path:-}" ] && continue
    # Rename detection is off: git renders a rename as "a => b", which is not a path a
    # pathspec can match, so every rename would look whitespace-only.
    # A binary file reports "-" for both counts; nothing to say about its whitespace.
    [ "$added" = "-" ] && continue

    # If ignoring whitespace makes the diff vanish, that is all the diff was.
    if [ -z "$(git diff -w --no-renames --numstat "${range[@]}" -- "$path")" ]; then
        printf '  %s  (+%s/-%s) - whitespace only\n' "$path" "$added" "$removed"
        found=$((found + 1))
    fi
done < <(git diff --no-renames --numstat "${range[@]}")

if [ "$found" -gt 0 ]; then
    echo
    echo "$found file(s) in $label change nothing but whitespace."
    echo "Restore them before committing:  git checkout <rev> -- <path>"
    echo "If the line endings are what changed, disable the filter for that command:"
    echo "  git -c core.autocrlf=false checkout <rev> -- <path>"
    echo "  git -c core.autocrlf=false add <path>"
    exit 1
fi

echo "No whitespace-only changes in $label."
