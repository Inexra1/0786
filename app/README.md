# Novamp AI Companion App

The first Novamp delivery is an installable Android application, not a ROM. It is designed for the Redmi Note 6 Pro and Android 9–11, with Android 10 as the primary validation target.

- Application ID: `ai.novamp.app`
- Minimum Android API: 28 (Android 9)
- Primary validation API: 29 (Android 10)
- Language: Kotlin
- UI: Android framework widgets; no third-party runtime dependencies
- Google Play Services: not required
- Core network permission: not requested

## Six-agent foundation

- AgentCatalog defines Core, Logic, Vision, Scholar, Lingua and Voice.
- AgentRouter provides a deterministic initial routing fallback based on request text and attachment/voice signals.
- Core remains the only user-facing chatbox.
- The Kotlin router is not yet the final model-powered decision engine.
- The native inference bridge and actual specialist engines are not yet connected.

## Privacy

The app requests no network, microphone, camera, storage or privileged permissions at this stage. Later imports will use Android's system document/photo pickers and explicit microphone permission only when the user activates voice input. Model downloads, if offered, will be a separate user-initiated setup flow; inference remains offline.

## Build

With JDK 17, Gradle 8.9 and Android SDK platform 35 installed:

```sh
gradle :app:assembleDebug
```

A successful APK build does not build, boot or validate a ROM and does not prove on-device model inference.
