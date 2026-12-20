# Novamp Local AI Architecture

## Product decision

Novamp is a **local-only, six-agent AI application**. All inference and specialist processing must run on the Redmi Note 6 Pro itself. No cloud inference, hosted AI fallback, remote model API, analytics upload, or mandatory account is part of the design. Wi-Fi may be used to download the application, models and offline language packs; it is not used for inference.

The first delivery is an Android app. The user's current test environment is Havoc OS based on Android 10, confirmed through ADB as API 29 on the Redmi Note 6 Pro. Android 9–11 are the allowed compatibility family, with Android 10 / API 29 as the primary target. A custom ROM is a later optional phase.

## Target device and constraints

- Device: Xiaomi Redmi Note 6 Pro, product codename tulip
- SoC class: Snapdragon 636 / ARM64
- Memory: 4 GB physical RAM (about 3.6 GiB visible to Android)
- Storage: 64 GB eMMC
- Initial inference backend: ARM64 CPU
- GPU/Vulkan, OpenCL, and NNAPI are optional experiments only after repeatable device testing.
- Keep one large generative model loaded at a time.
- A lightweight controller remains resident during model handoff; model weights can be unloaded.
- Inference must yield to foreground apps and must not keep the phone awake in the background.

## Six-agent design

| Agent | Name | Main responsibility | Initial engine |
|---|---|---|---|
| A | Novamp Core | Main chatbox, command understanding, delegation, final response | Qwen2.5 0.5B Instruct Q4 candidate |
| B | Novamp Logic | More demanding reasoning and multi-step problems | Optional Qwen2.5 1.5B Q4 candidate |
| C | Novamp Vision | Extract text from images and scanned pages | Offline OCR engine; evaluate Tesseract/PaddleOCR mobile |
| D | Novamp Scholar | Search imported notes, textbooks and PDFs | Local text extraction + SQLite FTS |
| E | Novamp Lingua | Translation and language assistance | Reuse the active local language model with a specialist prompt |
| F | Novamp Voice | Offline speech-to-text | Vosk or another validated offline recognizer |

These are six logical agents, not six separate models. C, D and F primarily use specialist engines. E reuses a language model. B's separate larger model is optional and must pass real-device tests.

## Single-model handoff

Only one large generative model may be resident at a time.

1. User communicates with Core through the single chat interface.
2. The lightweight controller records a bounded task and selects a specialist.
3. Core's model weights are asked to stop and are unloaded.
4. The controller waits for the runtime to confirm the model is actually released.
5. The selected specialist engine/model is loaded and runs locally.
6. The specialist returns a structured result and releases its working resources.
7. Core's model is loaded again when required.
8. Core incorporates the specialist result and answers the user.

The controller is not unloaded during this process. It owns the task state, scheduling, cancellation and model lifecycle. No UI or service may claim that RAM has been released before the backend confirms unload.

## Model candidates

These are candidates, not device-certified binaries. Exact GGUF files, tokenizer compatibility, licenses, runtime support and peak memory must be verified.

| Role | Candidate | Approximate planning size | Decision |
|---|---|---:|---|
| Core | Qwen2.5 0.5B Instruct GGUF Q4 | ~386 MB | First benchmark candidate |
| Core fallback | SmolLM2 360M Instruct GGUF Q4 | ~234 MB | Compare if Core is too slow or memory-heavy |
| Logic | Qwen2.5 1.5B Instruct GGUF Q4_K_M | ~986 MB | Experimental; not a default |
| Alternative | TinyLlama 1.1B Chat GGUF Q4 | ~670 MB | Experimental only |

Model file size is not runtime RAM usage. KV cache, context length, tokenizer, runtime buffers and Android processes add overhead. Begin with a short context and conservative thread count. Measure peak PSS, cold-load time, tokens/second, temperature and battery impact.

## Runtime

- Evaluate a pinned ARM64-compatible llama.cpp build for GGUF inference.
- CPU inference is the baseline.
- Keep model loading behind a small inference interface so model/runtime builds can be replaced without changing the UI.
- Do not run a multi-model council in the first release.
- Do not assume GPU or NNAPI acceleration from library presence alone.

## Specialist engines

- Vision: evaluate Tesseract and PaddleOCR mobile on printed pages, screenshots and supported languages. Handwriting is a separate capability and must not be promised without representative tests.
- Scholar: extract local document text, chunk it, index it with SQLite FTS and return source/page references. No remote embedding service.
- Lingua: use the shared local language model; test Hindi and English separately.
- Voice: evaluate offline Vosk models for Hindi and Indian English. Speech output is a separate offline component and is not assumed available until selected and tested.

## Privacy and offline guarantees

- Core features work in airplane mode after app/model/language assets have been imported.
- Core inference does not require Android INTERNET permission.
- No remote API keys, cloud endpoints, telemetry upload, remote crash uploads or background model downloads.
- Model assets are imported locally or downloaded through a separate explicit setup flow; show name, size, source, licence and checksum before activation.
- Keep documents and indexes on-device and provide local-data deletion controls.

## Android compatibility

- Primary target: Android 10 / API 29.
- Minimum compatibility target: Android 9 / API 28; Android 11 / API 30 also supported if dependencies pass tests.
- ARM64 native libraries only for the initial Redmi build.
- No Google Play Services dependency.
- Respect Android process lifecycle and foreground-service restrictions; no always-on inference.

## Acceptance gates

1. Build/install the app on the user's Havoc OS Android 10 environment without GApps or Google Play Services.
2. Verify core inference in airplane mode.
3. Load Qwen2.5 0.5B Q4 on the actual phone; record cold-load time, tokens/second, peak PSS, thermal behaviour and battery impact.
4. Repeat with SmolLM2 360M Q4.
5. Test model unload/reload and verify memory is returned.
6. Test OCR, document search and speech recognition independently before connecting them to Core.
7. Verify exactly one large generative model is resident at any time.
8. Publish exact model source, licence, artifact checksum, quantization, runtime commit and measured device results.

## Non-goals for the first milestone

- Cloud AI or remote inference
- Large language or vision models
- Parallel model loading / multi-agent inference
- Always-on listening
- Cloud sync, mandatory accounts or telemetry
- Framework-level ROM modifications solely to host the first AI prototype

## First implementation sequence

1. Complete the six-agent catalog and deterministic routing fallback.
2. Build the Android 9–11-compatible app shell with no network permission and no Google dependency.
3. Define the inference interface and model metadata/checksum format.
4. Build and validate the pinned ARM64 CPU runtime.
5. Benchmark Core model candidates on-device.
6. Implement the single-model handoff bridge.
7. Implement Scholar, Vision and Voice specialist adapters.
8. Add Logic and Lingua model prompts only after Core is stable.
