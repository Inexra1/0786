# Novamp Host

The first Novamp delivery is an installable Android application, targeting Android 10 / API 29 on the Redmi Note 6 Pro.

- Application ID: `ai.novamp.app`
- Minimum Android API: 28 (Android 9)
- Primary validation API: 29 (Android 10)
- Language: Kotlin; native Android framework UI
- No Google Play Services dependency
- No network permission; chat and file storage are local

## Implemented in the current foundation

- Chat-first screen with a simple message composer.
- Side drawer showing saved conversations only.
- Conversations stored privately on the device.
- Attachments selected directly in the chat through Android's system document picker, including multi-select.
- Attached files are staged in app-private storage. They are not permanently added to the library just because they were attached.
- A first-stage natural-language intent matcher recognises common save/keep/add-to-library phrases.
- When a save intent is recognised in the same message as the attachments, files are copied into the app-private library. A requested custom name is applied; otherwise the original filename is retained for now.

## Known limitations / next work

- The current intent matcher is a deterministic bootstrap. Agent A's local model must later handle varied natural language and context across turns.
- Automatic PDF heading extraction and title-based naming are not implemented yet.
- The chat currently persists messages locally but does not run AI inference; assistant replies are explicit status responses.
- The document library is private app storage, not yet indexed for retrieval by Agent D.
- No model runtime, OCR or voice engine is connected.

## Build

With JDK 17, Gradle 8.9 and Android SDK platform 35 installed:

```sh
gradle :app:assembleDebug
```

A successful APK build does not validate on-device inference.
