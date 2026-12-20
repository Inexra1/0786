# Novamp Six-Agent Execution Contract

## Product model

Novamp exposes one conversation surface: **Novamp AI**. The user does not need to select specialist agents manually. Core understands the request, delegates work when useful, receives the specialist result, and presents the response.

The six logical agents are:

| Agent | Name | Responsibility | Execution engine |
|---|---|---|---|
| Novamp AI | Novamp AI | Main chatbox, task understanding, delegation and final response | Compact local language model |
| Reasoning AI | Reasoning AI | Deeper reasoning and multi-step problem solving | Optional larger compact local language model |
| Vision AI | Vision AI | OCR and text extraction from images/scans | Offline OCR engine |
| Library AI | Library AI | Search locally imported documents and retrieve passages | Local text extraction + SQLite FTS |
| Language AI | Language AI | Translation and language assistance | Shared local language model with a specialist prompt |
| Voice AI | Voice AI | Offline speech recognition | Vosk or another validated offline recognizer |

These are six logical agents, not a requirement for six independent LLMs. C, D and F are specialist tools. E can reuse a language model already used by A. B's separate larger model is optional and must pass device benchmarks.

## Memory and handoff invariant

Only one large generative model may be resident at a time on the initial 4 GB device profile.

A lightweight controller remains available to:
1. receive the user's request;
2. retain a bounded task record and conversation reference;
3. decide or validate the specialist route;
4. request the active model to stop and unload;
5. wait for the runtime to confirm unload;
6. load the specialist model or tool;
7. execute the task and capture its result;
8. unload the specialist model if one was loaded;
9. reload Core's model when needed;
10. pass the specialist result back to Core for the user-facing answer.

The Core model weights may be unloaded. The small controller must not unload itself during handoff. A handoff must never claim memory has been released until the native runtime confirms unload.

For C, D and F, no generative model is required by default. The controller may release Core's model before running a memory-intensive tool, then reload Core after the tool completes.

## Initial routing policy

The Kotlin AgentRouter is a deterministic bootstrap and fallback, not the final intelligence of Core. It routes obvious image/OCR, document, voice, language and reasoning requests using task signals and keywords. Once Core's local model is integrated, Core should make the semantic decision; deterministic routing remains as a fallback and safety boundary.

Image example:
1. User sends an image and asks Core to explain its contents.
2. Core selects Vision.
3. Core's model weights are unloaded while the lightweight controller remains active.
4. Vision performs local OCR and returns extracted text plus confidence/diagnostics.
5. Vision releases its working resources.
6. Core's model is loaded again and explains the extracted text.

## Device and privacy constraints

- Initial device: Redmi Note 6 Pro, ARM64, 4 GB RAM class.
- Initial Android compatibility target: Android 10 / API 29, with Android 9–11 as the allowed platform family.
- No Google Play Services dependency.
- No cloud inference, remote AI APIs, remote document processing, telemetry upload or mandatory account.
- Wi-Fi may be used by the user to obtain the app, model files and offline language packs. Inference and agent execution remain local.
- The core app must not require network permission for inference.
- One active generative model at a time; no multi-model council in the first release.
- Model size on disk is not a substitute for measured peak RAM.

## Current implementation boundary

- AgentCatalog.kt defines the six logical agents and their engine types.
- AgentRouter.kt provides initial deterministic task routing.
- The Rust scheduler/orchestrator/runtime crates provide model lifecycle and memory-admission contracts.
- No Android JNI bridge, actual llama.cpp inference, OCR execution, Vosk execution or complete end-to-end handoff is claimed by these interfaces yet.

## Acceptance tests

1. Every request routes to exactly one initial agent in the bootstrap router.
2. Image requests route to Vision; document requests to Scholar; voice input to Voice.
3. Specialist completion returns control to Core.
4. Core's model is not reported unloaded until backend unload confirms completion.
5. No two large generative models are resident simultaneously.
6. Offline mode works after all required assets have been imported.
7. Repeated load/unload cycles return memory close to the pre-load baseline.
8. On-device tests record peak PSS, available RAM, latency, thermal behaviour and crash rate.


## User-visible response attribution

The user interacts with Novamp AI as the master assistant. When Novamp AI delegates a task to a specialist and that specialist returns a result, the chat transcript must visibly identify the responding specialist with a line in this form:

`Vision AI has answered`

Use the exact display name from AgentCatalog followed by `has answered`. Novamp AI's own final response is labelled `Novamp AI has answered`. The attribution is part of the persisted chat message, so it remains visible when a saved conversation is reopened. Do not display internal enum identifiers or letter labels in the conversation UI.
