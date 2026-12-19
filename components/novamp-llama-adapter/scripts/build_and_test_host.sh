#!/usr/bin/env bash
set -euo pipefail

# Host-side (Linux x86_64) build and test driver for the Novamp llama.cpp
# adapter. It downloads the PINNED llama.cpp revision, verifies it, builds
# the adapter + tests, generates the synthetic test fixture and runs ctest.
#
# This is NOT an Android/ARM64 build and does not touch a device. The NDK
# build scaffold for the pinned revision lives separately in
# tools/build-llama-android.sh (on the foundation-docs branch); this script
# deliberately does not modify it.
#
# Optional environment:
#   NOVAMP_LLAMA_SOURCE_DIR  reuse an existing pinned llama.cpp checkout
#                            (git checkout at the pin, or a tarball
#                            extraction stamped by this script)
#   NOVAMP_ADAPTER_BUILD_DIR CMake build directory (default: $TMPDIR/...)
#   NOVAMP_BUILD_JOBS        parallel build jobs (default: nproc)

readonly LLAMA_COMMIT="075e6c75d97b12089026c8cfa78256ae3ba183da"
readonly LLAMA_TARBALL_URL="https://codeload.github.com/ggml-org/llama.cpp/tar.gz/${LLAMA_COMMIT}"
readonly LLAMA_TARBALL_SHA256="9c274bb7e279146402713112c75de6031f7200760717466f4ea14c2fc50ffb32"

die() {
    echo "ERROR: $*" >&2
    exit 1
}

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
adapter_dir="$(cd "${script_dir}/.." && pwd)"
repo_root="$(cd "${adapter_dir}/../.." && pwd)"

for tool in cmake python3 tar sha256sum curl; do
    command -v "$tool" >/dev/null 2>&1 || die "required host tool not found: $tool"
done
command -v git >/dev/null 2>&1 || die "required host tool not found: git"

jobs="${NOVAMP_BUILD_JOBS:-$(nproc 2>/dev/null || echo 2)}"
source_dir="${NOVAMP_LLAMA_SOURCE_DIR:-${TMPDIR:-/tmp}/novamp-llama.cpp-${LLAMA_COMMIT}}"
build_dir="${NOVAMP_ADAPTER_BUILD_DIR:-${TMPDIR:-/tmp}/novamp-llama-adapter-build}"

# --- Obtain the pinned llama.cpp source, verifying the revision. ---------
stamp="${source_dir}/.nla-pinned-commit"
if [[ -d "${source_dir}/.git" ]]; then
    remote_url="$(git -C "${source_dir}" remote get-url origin 2>/dev/null || true)"
    if [[ "$remote_url" != "https://github.com/ggml-org/llama.cpp"* ]]; then
        die "existing source directory has unexpected origin: ${remote_url}"
    fi
    git -C "${source_dir}" fetch --quiet origin "${LLAMA_COMMIT}" || true
    git -C "${source_dir}" checkout --quiet --detach "${LLAMA_COMMIT}"
    actual="$(git -C "${source_dir}" rev-parse HEAD)"
    [[ "$actual" == "$LLAMA_COMMIT" ]] || die "source revision mismatch: expected ${LLAMA_COMMIT}, got ${actual}"
elif [[ -f "$stamp" ]] && [[ "$(cat "$stamp")" == "$LLAMA_COMMIT" ]]; then
    echo "Reusing verified llama.cpp extraction at ${source_dir}"
elif [[ -e "$source_dir" ]]; then
    die "source path exists but is not a pinned checkout: ${source_dir}"
else
    echo "Downloading pinned llama.cpp ${LLAMA_COMMIT} ..."
    tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/novamp-llama-dl.XXXXXX")"
    trap 'rm -rf "$tmp_dir"' EXIT
    curl -fsSL -o "${tmp_dir}/llama.tar.gz" "$LLAMA_TARBALL_URL"
    echo "${LLAMA_TARBALL_SHA256}  ${tmp_dir}/llama.tar.gz" | sha256sum -c - >/dev/null \
        || die "llama.cpp tarball sha256 mismatch"
    tar -xzf "${tmp_dir}/llama.tar.gz" -C "$tmp_dir"
    [[ -d "${tmp_dir}/llama.cpp-${LLAMA_COMMIT}" ]] || die "unexpected tarball layout"
    mkdir -p "$(dirname "$source_dir")"
    mv "${tmp_dir}/llama.cpp-${LLAMA_COMMIT}" "$source_dir"
    printf '%s\n' "$LLAMA_COMMIT" > "$stamp"
fi

[[ -f "${source_dir}/include/llama.h" ]] || die "llama.h missing under ${source_dir}"

# --- Configure, build, test. ---------------------------------------------
generator_args=()
if command -v ninja >/dev/null 2>&1; then
    generator_args=(-G Ninja)
fi

cmake -S "$adapter_dir" -B "$build_dir" "${generator_args[@]}" \
    -DCMAKE_BUILD_TYPE=Release \
    -DLLAMA_CPP_SOURCE_DIR="$source_dir"

cmake --build "$build_dir" --parallel "$jobs"

ctest --test-dir "$build_dir" --output-on-failure

printf '\nHost build and tests completed for pinned llama.cpp revision %s\n' "$LLAMA_COMMIT"
printf 'Build directory: %s\n' "$build_dir"
printf 'This ran on the build host only. No Android/ARM64 build or device test was performed.\n'
