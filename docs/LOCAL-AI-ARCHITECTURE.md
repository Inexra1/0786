# Novamp Local AI Architecture

## Product decision

Novamp AI is **local-only and offline-first**. Inference must run on the Redmi Note 6 Pro itself. No cloud inference, hosted AI fallback, remote model API, analytics upload, or mandatory account is part of the design. Do not add a cloud mode as a fallback.

The Android 10 / LineageOS 17.1 device target remains unchanged by this AI decision. The AI layer is an application/service layer first; it must not require rebuilding the Android framework to prove the first milestone.

## Target device and constraints

- Device: Xiaomi Redmi Note 6 Pro, codename `tulip`
- SoC class: Snapdragon 636 / ARM64
- Memory: 4 GB physical RAM (about 3.6 GiB visible to Android)
- Storage: 64 GB eMMC
- Initial inference backend: CPU on ARM64
- GPU/Vulkan, OpenCL, and NNAPI are optional experiments only after a repeatable device test proves they work correctly and efficiently.
- Keep one generative model loaded at a time. Unload it before starting another large model or OCR pipeline.
- Inference must yield to Android foreground apps and must not keep the phone awake in the background.

## Initial compact model candidates

These are candidate artifacts, not yet device-certified binaries. Exact GGUF files, tokenizer compatibility, licenses, runtime support, and peak memory must be verified before shipping.

| Role | Candidate | Approximate Q4 size from prior planning | Decision |
|---|---|---:|---|
| Primary small chat model | Qwen2.5 0.5B Instruct, GGUF Q4 | ~386 MB | First candidate to benchmark |
| Small fallback | SmolLM2 360M Instruct, GGUF Q4 | ~234 MB | Fallback if primary is too slow or memory-heavy |
| Optional larger model | TinyLlama 1.1B Chat, GGUF Q4 | ~670 MB | Do not enable by default; test only after baseline |
| Optional larger model | Qwen2.5 1.5B Instruct, GGUF Q4_K_M | ~986 MB | Experimental; not the default for 4 GB RAM |

File size is not runtime RAM usage. KV cache, context length, tokenizer, runtime buffers, and Android processes add memory overhead. Start with a short context and conservative thread count; measure peak PSS, latency, temperature, and battery use on the actual phone.

## Runtime

- Evaluate a pinned, ARM64-compatible `llama.cpp` build for GGUF inference.
- Prefer CPU inference as the known baseline.
- Keep model loading behind a small Novamp inference interface so models and runtime builds can be swapped without changing the UI.
- No simultaneous multi-model council. If a council mode is later added, it must run models sequentially, release memory between runs, and be opt-in.
- Do not assume Vulkan, OpenCL, or NNAPI acceleration from the presence of libraries or feature properties alone.

## Local reading and study features

- OCR: evaluate a mobile OCR engine such as PaddleOCR mobile for printed pages. Treat handwriting recognition as a separate, unproven capability; do not promise reliable handwritten-text reading until measured on representative samples.
- Document retrieval: use on-device text extraction, chunking, and a small local index (for example SQLite/FTS). Retrieve relevant textbook passages locally and pass only those passages to the currently loaded model.
- Maths: start with retrieval and prompt templates. A larger specialised maths model is not a default dependency; benchmark it separately before considering it.
- Images: do not load a vision-language model by default. Camera/photo understanding is outside the first milestone until a genuinely small compatible model is validated.

## Privacy and offline guarantees

- Core AI features must work with airplane mode enabled after the model and app assets are installed.
- Do not request INTERNET permission for the core inference app.
- No remote API keys, cloud endpoints, telemetry, remote crash uploads, or background model downloads.
- Model files are imported locally by the user or installed as optional local assets. The app must show the model name, file size, and checksum before activation.
- Keep private documents and indexes on-device. Provide a clear local-data deletion control.
- Any optional online feature must be a separate component and is out of scope for this local-only product decision.

## Android 10 compatibility

- Target Android 10 / API 29 for the first application integration.
- Build native inference libraries for `arm64-v8a`; verify the minimum Android API and NDK requirements of the pinned runtime.
- Avoid depending on Google Play Services. The app must be installable and usable on a GApps-free LineageOS installation.
- Keep the Android app process lifecycle and foreground-service rules compatible with Android 10. Do not run continuous inference in the background.

## Acceptance gates

1. **Offline gate:** install and run the app with airplane mode enabled; verify no network permission or network traffic is required.
2. **Runtime gate:** load Qwen2.5 0.5B Q4 on the actual phone; record cold-load time, tokens/second, peak PSS, thermal behaviour, and battery impact.
3. **Fallback gate:** repeat the same test with SmolLM2 360M Q4.
4. **Stability gate:** run repeated prompts, background/foreground transitions, low-memory conditions, and model unload/reload tests without crashes or persistent memory growth.
5. **Study gate:** test OCR and local retrieval independently before connecting their outputs to the language model.
6. **Release gate:** publish exact model source, license, artifact checksum, quantization, runtime commit, and measured device results. Never label a model "compatible" based only on parameter count or file size.

## Non-goals for the first milestone

- Cloud AI or remote inference of any kind
- Large language or vision models
- Parallel model loading / multi-agent inference
- Always-on listening or background assistant
- Cloud sync, accounts, telemetry, or remote document processing
- Framework-level ROM modifications solely to host the first AI prototype

## First implementation sequence

1. Add an Android 10-compatible app shell with no network permission and no Google dependency.
2. Define the inference interface and model metadata/checksum format.
3. Build and validate the pinned ARM64 CPU runtime.
4. Benchmark Qwen2.5 0.5B Q4 and SmolLM2 360M Q4 on-device.
5. Implement local document indexing and OCR as separate modules.
6. Integrate only the components that pass memory, stability, and offline acceptance gates.
