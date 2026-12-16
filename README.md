# Novamp AI Appliance

A dedicated, local-first AI appliance project targeting the Xiaomi Redmi Note 6 Pro (tulip).

## Project goals

- Run compact local AI models on-device where practical.
- Expose a private local-network service for one primary client and, occasionally, one secondary client.
- Route requests through a lightweight master orchestrator to specialist models and tools.
- Keep a persistent local PDF/textbook library with searchable, page-cited retrieval.
- Make cloud AI an optional, explicit fallback rather than the default.
- Prioritize reliability, memory safety, privacy, and measured performance over model size.

## Target hardware

- Device: Xiaomi Redmi Note 6 Pro (tulip)
- SoC: Qualcomm Snapdragon 636 (ARM64)
- RAM: 4 GB
- Internal storage: 64 GB advertised capacity
- Removable storage: 16 GB microSD currently available

## Platform direction

Android 9 Go (API 28) is the current target to investigate because the planned Android inference runtime has an API 28 build path. This is a development direction, not a claim that a compatible ROM already boots on this device. Device-specific boot, kernel, vendor, partition, camera, Wi-Fi, and peripheral compatibility must be validated before implementation is considered complete. Android 10 Go is the fallback if a required dependency cannot work on API 28.

## Current status

**Planning and repository foundation.** No ROM image, kernel, inference runtime, or model has yet been validated on the target device in this repository.

See:
- [Architecture](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Device validation plan](docs/DEVICE-VALIDATION.md)
- [Model and runtime evaluation](docs/MODEL-STACK.md)

## Working principles

1. Measure on the actual phone; do not infer runtime RAM from model file size.
2. Keep heavyweight models on-demand and unload them when idle.
3. Share model runtimes between clients; queue work rather than duplicating model processes.
4. Keep uploaded books and their indexes persistent across restarts and model changes.
5. Cite source book, chapter, and page when answering from stored documents.
6. Never send documents to a cloud provider without clear, per-use user approval.
7. Keep API keys out of source control, ROM images, and browser code.
8. Use separate branches and clearly assigned ownership when multiple contributors work in parallel.

## Scope note

This repository is independent of the earlier Android 13 novamp-os project. Reuse from that project is allowed only after compatibility review.
