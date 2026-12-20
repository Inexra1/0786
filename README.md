# Novamp

A local-first, six-agent AI system for the Xiaomi Redmi Note 6 Pro. The first delivery is an installable Android companion app; a customised ROM is a later, optional phase.

## Current product direction

**Build and validate Novamp AI as an app first.** The initial compatibility target is Android 10 / API 29 on the Redmi Note 6 Pro, using the user's currently installed Havoc OS Android 10 environment on the Redmi Note 6 Pro. The device has been confirmed at API 29 through ADB. Android 9–11 remain the allowed platform family.

- No GApps or Google Play Services dependency.
- No cloud inference, remote AI APIs, telemetry uploads, or mandatory accounts.
- Wi-Fi may be used to obtain the app, model files and offline language packs.
- All inference, OCR, document retrieval and speech recognition run locally.
- The lightweight controller remains available; only one large generative model is resident at a time.
- Keep the currently bootable Havoc OS installation intact during app development; do not change recovery, partitions or ROM as part of ordinary Novamp app work.

## Six-agent design

| Agent | Name | Responsibility |
|---|---|---|
| A | Novamp Core | Main chatbox, command understanding, delegation and final response |
| B | Novamp Logic | Deeper reasoning and multi-step problem solving |
| C | Novamp Vision | Local OCR and text extraction from images/scans |
| D | Novamp Scholar | Search locally imported documents and retrieve passages |
| E | Novamp Lingua | Translation and language assistance using a shared local model |
| F | Novamp Voice | Offline speech recognition |

The six agents are logical specialists, not six simultaneously resident LLMs. C, D and F primarily use dedicated local tools; E can reuse the language model; B's separate model remains optional pending device benchmarks. See [Agent execution contract](docs/AGENT-EXECUTION-CONTRACT.md).

## Target device

- Device: Xiaomi Redmi Note 6 Pro
- Device codename: `tulip` (some source/device-tree projects use `twolip`; verify each artifact against its own maintainer documentation)
- SoC class: Snapdragon 636 / ARM64
- RAM: 4 GB installed class; Linux previously reported about 3.59 GiB visible
- Storage: 64 GB advertised capacity

## AI model and runtime candidates

- Main model candidate: Qwen2.5 0.5B Instruct, quantized GGUF Q4.
- Smaller fallback: SmolLM2 360M Instruct, quantized GGUF Q4.
- Optional reasoning candidate: Qwen2.5 1.5B Instruct Q4, only if memory and speed benchmarks pass.
- Runtime candidate: llama.cpp on ARM64 CPU.
- OCR candidate: a mobile offline OCR engine.
- Document search: local text extraction and SQLite FTS.
- Voice recognition: Vosk or another validated offline engine.

These are candidates, not device-certified components. File size is not peak RAM usage. Every model/runtime/engine must pass exact artifact, licence, compatibility, memory, latency and stability checks on the phone.

## Repository implementation status

The repository currently contains:
- A chat-first Kotlin Android app with a saved-conversation drawer.
- Local conversation persistence.
- In-chat multi-file selection through Android's system picker.
- App-private staging for attachments and a separate permanent local document library.
- A conservative first-stage natural-language save-intent matcher.
- Six-agent catalog and deterministic bootstrap task router.
- Rust controller, scheduler, orchestrator and runtime lifecycle/memory contracts.
- llama.cpp Android build scaffold and integration notes.
- Android ROM/device research retained for a possible later custom-ROM phase.

The save-intent matcher is only a bootstrap and currently handles explicit save phrases in the same message as the attachment; it is not yet model-powered or context-aware across turns. Automatic PDF heading extraction, document indexing, model inference, OCR, speech recognition and specialist handoff are not yet connected. No ROM has been built or installed by this repository.

## Development constraints

1. App-first: prove the six-agent system on a compatible Android 10–11 installation before any ROM work.
2. Keep the current phone installation untouched until the user explicitly chooses otherwise and compatibility/backup/restore checks are complete.
3. No GApps or Google Play Services dependency.
4. No network permission for core inference; Wi-Fi downloads are a separate user-controlled setup step.
5. Keep proprietary blobs, donor firmware, credentials and personal device captures out of Git.
6. Use CI or a suitable build host for Android builds; do not assume the 4 GB Windows laptop can build a full Android ROM.
7. Do not claim a model or ROM works until it has been tested on the actual device.

## Key documents

- [Six-agent execution contract](docs/AGENT-EXECUTION-CONTRACT.md)
- [Local AI architecture](docs/LOCAL-AI-ARCHITECTURE.md)
- [Model stack evaluation](docs/MODEL-STACK.md)
- [Android app module](app/README.md)
- [ROM architecture and future milestones](docs/ROM-ARCHITECTURE.md)
- [Android runtime integration](docs/ANDROID-RUNTIME-INTEGRATION.md)
- [Document library design](docs/DOCUMENT-LIBRARY-DESIGN.md)
- [llama.cpp integration](docs/LLAMA-CPP-INTEGRATION.md)
- [Device capability profile](docs/DEVICE-CAPABILITY-PROFILE.md)
- [Security and data protection](docs/SECURITY-AND-DATA-PROTECTION.md)
