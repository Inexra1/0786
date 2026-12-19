#!/usr/bin/env bash
# Stage Novamp's pinned local manifest and product makefiles into an Android
# source workspace. This script does not sync source, extract vendor blobs,
# compile Android, or touch a connected phone.

set -euo pipefail

usage() {
    echo "Usage: $0 /path/to/android-10-source-root" >&2
    echo "Run repo init first; this script stages the Novamp local manifest and product layer." >&2
}

if [[ $# -ne 1 ]]; then
    usage
    exit 2
fi

if ! command -v repo >/dev/null 2>&1; then
    echo "ERROR: the Android repo tool is not installed or not on PATH." >&2
    exit 1
fi

NOVAMP_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE_ROOT="$(cd "$1" 2>/dev/null && pwd)" || {
    echo "ERROR: Android source root does not exist: $1" >&2
    exit 1
}

if [[ ! -d "$SOURCE_ROOT/.repo" ]]; then
    echo "ERROR: $SOURCE_ROOT is not an initialized Repo workspace (.repo is missing)." >&2
    exit 1
fi

copy_same_or_new() {
    local source_file="$1"
    local target_file="$2"

    if [[ -e "$target_file" ]]; then
        if cmp -s "$source_file" "$target_file"; then
            echo "unchanged: ${target_file#"$SOURCE_ROOT"/}"
            return
        fi
        echo "ERROR: refusing to overwrite a different existing file: $target_file" >&2
        echo "Review it manually; no existing file was changed." >&2
        exit 1
    fi

    mkdir -p "$(dirname "$target_file")"
    install -m 0644 "$source_file" "$target_file"
    echo "staged: ${target_file#"$SOURCE_ROOT"/}"
}

copy_same_or_new \
    "$NOVAMP_ROOT/manifests/novamp-twolip-android10.xml" \
    "$SOURCE_ROOT/.repo/local_manifests/novamp-twolip-android10.xml"

while IFS= read -r -d '' source_file; do
    relative_path="${source_file#"$NOVAMP_ROOT/vendor/novamp/"}"
    copy_same_or_new "$source_file" "$SOURCE_ROOT/vendor/novamp/$relative_path"
done < <(find "$NOVAMP_ROOT/vendor/novamp" -type f -print0)

echo
echo "Novamp Android 10 source configuration staged."
echo "Next: cd "$SOURCE_ROOT" && repo sync -c -j4"
echo "This did not extract proprietary blobs, run a build, or modify a phone."
