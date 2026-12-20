# Novamp

Novamp is a private, offline-first Android AI assistant being developed for personal use on a Redmi Note 6 Pro (tulip).

## Current app foundation

The Android application under `android/` is based on the upstream [Hush AI Android project](https://github.com/hushai-app/hushai-android), licensed under Apache License 2.0. Its upstream license and attribution are retained in `android/LICENSE`.

The inherited foundation provides:
- Native Android chat UI built with Kotlin and Jetpack Compose.
- Local GGUF model management and llama.cpp JNI inference.
- Local conversation storage.
- PDF/document text extraction and OCR support.
- Android 10 minimum target and ARM64 build.

Novamp-specific changes so far:
- Application ID changed to `app.novamp.android`.
- App display name changed to Novamp.
- Native compilation target lowered to baseline ARMv8-A instead of ARMv8.2 dot-product/FP16 instructions, avoiding unsupported CPU instruction assumptions on Snapdragon 636.
- Google Play in-app review integration removed.
- Android CI workflow added to build and publish a debug APK artifact.

## Target device

- Xiaomi Redmi Note 6 Pro (tulip)
- Qualcomm Snapdragon 636
- 4 GB RAM / 64 GB storage
- Android 10 (API 29)

## Build

The Android project is in `android/`. GitHub Actions workflow `Novamp Android APK` builds:

`android/app/build/outputs/apk/debug/app-debug.apk`

The workflow uploads the APK as the `novamp-debug-apk` artifact. The first native build downloads the pinned llama.cpp source, so it needs network access during CI. After model download, inference is designed to run locally.

## Planned Novamp work

1. Verify and stabilise the inherited app build on Android 10 / ARM64.
2. Redesign the interface and implement Master AI orchestration.
3. Add five useful specialist capabilities: Reasoning AI, Vision AI, Library AI, Language AI and Voice AI.

The six agents are logical specialist roles, not six simultaneously loaded large language models. The initial design will keep one generative model loaded at a time and use lightweight local tools for OCR, document search and speech.

## Status

The source foundation and APK workflow have been imported on branch `novamp/hushai-foundation`. The APK is **not yet verified**; check the latest GitHub Actions run before treating it as installable.

This repository does not currently contain a custom ROM or bootable Android OS image. The current milestone is the Novamp Android application.
