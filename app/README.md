# Novamp AI Android app

This is the first native Android application shell for Novamp AI.

- Application ID: `ai.novamp.app`
- Minimum Android API: 29 (Android 10)
- Compile/target API: 35
- Language: Kotlin
- UI: Android framework widgets; no third-party runtime dependencies

## Current scope

The launcher activity is a status and roadmap screen only. It intentionally
reports the model runtime, document indexing, and LAN service as unavailable.
The manifest requests no network, storage, microphone, camera, or privileged
permissions. No model is loaded and no listener is opened.

## Build

With JDK 17, Gradle 8.9, and Android SDK platform 35 installed:

```sh
gradle :app:assembleDebug
```

The repository's Android workflow installs the required SDK and runs this
build in CI. This module is not a ROM image and does not modify the device's
installed Android system.
