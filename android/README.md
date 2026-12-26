# Novamp Android application

This directory contains the Android app adapted from Hush AI.

## Upstream source and licence

- Upstream: https://github.com/hushai-app/hushai-android
- Upstream licence: Apache License 2.0
- The upstream LICENSE file is retained here.
- Existing copyright and licence notices in source files must be preserved in future changes.

## AI model download

Novamp's recommended model for the Redmi Note 6 Pro (4 GB RAM) is **Qwen3 0.6B Q4_K_M (GGUF)**.

- Direct download: https://huggingface.co/bartowski/Qwen_Qwen3-0.6B-GGUF/resolve/main/Qwen_Qwen3-0.6B-Q4_K_M.gguf
- Model file name in the app: `qwen3-0.6b-q4.gguf`
- Approximate download size: 484 MB
- In Novamp, choose **Host → Swift → Download**. The app downloads this model into its private model directory.
- Only the Redmi host needs the model. A phone connecting to the Redmi over the same Wi-Fi network sends prompts to the host and does not download a copy.

Model metadata (including download URLs) is catalogued in `app/src/main/java/app/hushai/android/ModelCatalog.kt`; `LLMEngine.kt` derives its downloadable-models map from it. The model binary is not stored in this Git repository; it is downloaded directly from the Hugging Face model repository. Review the model repository's licence and terms before redistribution.

## Build

Use JDK 17, Android SDK platform 36 / extension 36.1, Android NDK 27.2.12479018, and CMake 3.22.1. From this directory:

```sh
gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is generated at:

`app/build/outputs/apk/debug/app-debug.apk`

GitHub Actions performs this build and uploads the APK as an artifact named `novamp-debug-apk`.

The debug artifact is built so it is **directly installable on a phone** (Android 10 / API 29+)
without `adb install -t`. `android/gradle.properties` sets
`android.injected.testOnly=false`, which stops the debug APK from being marked as a
test-only package by the `androidx.compose.ui.test.manifest` instrumentation injection. A
CI step fails the build if the merged manifest ever declares `android:testOnly="true"`.

## Device compatibility

- Minimum Android: 10 (API 29)
- Target ABI: arm64-v8a
- Target test device: Redmi Note 6 Pro / Snapdragon 636

The inherited native build previously forced ARMv8.2-A dot-product and FP16 CPU instructions. Novamp currently compiles for baseline ARMv8-A to avoid requiring those optional CPU extensions. This is a conservative compatibility setting, not a performance benchmark.

## Privacy and connectivity

The app needs network permission for the user's explicit model downloads. Model inference and conversation storage are local. No analytics or cloud inference integration is intentionally added. Network behavior and third-party dependencies still require a full audit before describing the app as completely offline.

## Current limitations

- This is an imported and lightly adapted foundation, not a completed Novamp product.
- The six-agent orchestration layer has not yet been implemented.
- The APK build must pass in CI and then be installed and tested on the target phone.
- Model speed, peak RAM, thermal behavior and stability have not yet been measured on the Redmi Note 6 Pro.
