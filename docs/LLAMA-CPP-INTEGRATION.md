# llama.cpp CPU backend integration

**Status:** pinned native-library build scaffold; not yet compiled in CI or on the target phone. This does not claim that Novamp can load a GGUF model yet.

## Decision for the first backend

Use upstream **llama.cpp** as the first inference-engine candidate, behind the existing Rust `ModelBackend` trait. The first target is a static, CPU-only Android ARM64 build. Do not enable Vulkan/OpenCL/NNAPI acceleration in this first pass: the phone advertises Vulkan support, but actual compute support and stable inference integration have not been demonstrated.

The exact upstream source revision inspected and pinned for this scaffold is:

- Repository: https://github.com/ggml-org/llama.cpp
- Commit: `075e6c75d97b12089026c8cfa78256ae3ba183da`
- Commit date: 2026-12-19
- Upstream commit URL: https://github.com/ggml-org/llama.cpp/commit/075e6c75d97b12089026c8cfa78256ae3ba183da

This is a development commit pin, not a claim that it is a long-term upstream release. Updating it requires reviewing API changes and rerunning the build and inference acceptance tests.

## Build scaffold

Run from a Linux x86_64 build host with CMake, Ninja, Git, and Android NDK installed:

```sh
export ANDROID_NDK_HOME=/absolute/path/to/android-ndk
tools/build-llama-android.sh
```

Optional environment variables:

- `NOVAMP_LLAMA_SOURCE_DIR`: checkout location. Defaults to a revision-named directory under the host temporary directory.
- `NOVAMP_LLAMA_BUILD_DIR`: CMake build/install directory. Defaults to `out/llama-android-arm64` under the current repository.
- `NOVAMP_BUILD_JOBS`: parallel build jobs. Defaults to 2 to avoid excessive host memory pressure.

The script checks out the exact commit in detached mode, verifies the resulting SHA, and configures:
- Android ABI `arm64-v8a`, minimum native platform API 28.
- Release build, static libraries.
- CPU backend only; `GGML_NATIVE=OFF` so the build does not use the build host's CPU features.
- Tests, examples, tools, server, app, OpenSSL, subprocess support, Vulkan, OpenCL, CUDA, HIP, Metal, WebGPU and LTO disabled.

The script builds and installs the upstream `llama` library target. It does not vendor upstream source into this repository, download a model, produce an APK, or modify the phone. Keep the upstream checkout and build output outside version control.

## Integration boundary still required

The native library build is only the first dependency. The next implementation tasks are:

1. Add a small C++ adapter around the pinned public `llama.h` API. It must own model/context lifetime and expose opaque handles rather than C++ objects across JNI.
2. Define a narrow C ABI with create/load, generate, cancel, unload, and destroy operations. Every function must return an explicit status and bounded error text.
3. Enforce one model/context at a time. Do not accept arbitrary model paths from network clients; Android supplies a validated app-private model handle/path.
4. Run native calls only on the dedicated inference worker, never on the Android main thread.
5. Poll Novamp's cancellation token between generation steps. Cancellation is cooperative; document that an in-progress native operation may not stop immediately.
6. Map native errors and measured memory use into `BackendError`; do not report load success until the model is fully loaded.
7. Add host-side adapter tests with a tiny legally redistributable test fixture, then Android ARM64 smoke tests.
8. Only after that should the JNI/Android service call the adapter.

## Model and memory policy

No model is selected by this change. The previously discussed 1.5B quantized model remains only a candidate. Before testing any model, record its exact source revision, licence, GGUF file size, quantization, tokenizer/template, checksum and context configuration.

Do not infer RAM fit from GGUF file size. The Redmi Note 6 Pro baseline reports about 3.59 GiB usable RAM and around 1.09 GiB available in one idle snapshot, with ZRAM also present. That is not enough evidence to approve a particular model. Populate `ModelProfile` only from measurements of the exact runtime/model/context on the phone, including peak process RSS, system memory headroom, load time, generation speed, thermal behaviour and repeated unload/reload stability. ZRAM is not equivalent to physical RAM.

## Acceptance gates

- [ ] Script checks out the exact upstream commit and rejects a mismatched SHA.
- [ ] Android NDK build completes for `arm64-v8a` with CPU-only configuration.
- [ ] Installed library symbols and ABI are inspected.
- [ ] C ABI adapter loads a known test GGUF and generates a bounded response.
- [ ] Cancellation, load failure, malformed model, and unload/reload paths are tested.
- [ ] On-device measurements prove memory and thermal acceptability before selecting a production model.
- [ ] No public listener, cloud transfer, root requirement, or phone partition modification is introduced by the inference backend.

## Current limitations

No llama.cpp source is committed, no Android native library has yet been built, no C ABI/JNI adapter exists, and no GGUF model has been downloaded or executed. This document and build script are scaffolding for the next engineering step, not evidence of working inference.
