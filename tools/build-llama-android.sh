#!/usr/bin/env bash
set -euo pipefail

# Reproducible CPU-only Android ARM64 build of the pinned llama.cpp libraries.
# This builds native libraries only; it does not build an Android app or run inference.

readonly LLAMA_REPOSITORY="https://github.com/ggml-org/llama.cpp.git"
readonly LLAMA_COMMIT="075e6c75d97b12089026c8cfa78256ae3ba183da"

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "ERROR: ANDROID_NDK_HOME must point to an installed Android NDK." >&2
  exit 2
fi
if [[ ! -f "$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" ]]; then
  echo "ERROR: Android NDK CMake toolchain not found under ANDROID_NDK_HOME." >&2
  exit 2
fi
for tool in git cmake ninja; do
  command -v "$tool" >/dev/null 2>&1 || {
    echo "ERROR: required host tool not found: $tool" >&2
    exit 2
  }
done

readonly source_dir="${NOVAMP_LLAMA_SOURCE_DIR:-${TMPDIR:-/tmp}/novamp-llama.cpp-${LLAMA_COMMIT}}"
readonly build_dir="${NOVAMP_LLAMA_BUILD_DIR:-${PWD}/out/llama-android-arm64}"
readonly toolchain="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake"

if [[ -d "$source_dir/.git" ]]; then
  remote_url="$(git -C "$source_dir" remote get-url origin)"
  if [[ "$remote_url" != "$LLAMA_REPOSITORY" ]]; then
    echo "ERROR: existing source directory has unexpected origin: $remote_url" >&2
    exit 3
  fi
  git -C "$source_dir" fetch --quiet origin "$LLAMA_COMMIT"
elif [[ -e "$source_dir" ]]; then
  echo "ERROR: source path exists but is not a Git checkout: $source_dir" >&2
  exit 3
else
  mkdir -p "$(dirname "$source_dir")"
  git clone --filter=blob:none "$LLAMA_REPOSITORY" "$source_dir"
fi

git -C "$source_dir" checkout --detach "$LLAMA_COMMIT"
actual_commit="$(git -C "$source_dir" rev-parse HEAD)"
if [[ "$actual_commit" != "$LLAMA_COMMIT" ]]; then
  echo "ERROR: source revision mismatch: expected $LLAMA_COMMIT, got $actual_commit" >&2
  exit 3
fi

cmake -S "$source_dir" -B "$build_dir" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$toolchain" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_INSTALL_PREFIX="$build_dir/install" \
  -DBUILD_SHARED_LIBS=OFF \
  -DLLAMA_BUILD_COMMON=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_TOOLS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=OFF \
  -DLLAMA_BUILD_APP=OFF \
  -DLLAMA_BUILD_MTMD=OFF \
  -DLLAMA_OPENSSL=OFF \
  -DLLAMA_SUBPROCESS=OFF \
  -DGGML_NATIVE=OFF \
  -DGGML_CPU=ON \
  -DGGML_CUDA=OFF \
  -DGGML_HIP=OFF \
  -DGGML_VULKAN=OFF \
  -DGGML_OPENCL=OFF \
  -DGGML_METAL=OFF \
  -DGGML_WEBGPU=OFF \
  -DGGML_LLAMAFILE=OFF \
  -DGGML_LTO=OFF \
  -DGGML_CCACHE=OFF

cmake --build "$build_dir" --parallel "${NOVAMP_BUILD_JOBS:-2}" --target llama
cmake --install "$build_dir"

printf '\nBuild completed for pinned llama.cpp revision %s\n' "$actual_commit"
printf 'Install prefix: %s\n' "$build_dir/install"
printf 'This is a library build only. No model was downloaded or executed.\n'
