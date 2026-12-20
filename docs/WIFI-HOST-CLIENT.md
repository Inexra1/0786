# Novamp Wi-Fi host/client architecture

## Decision

The Redmi Note 6 Pro is the inference host. A second phone is a client and sends prompts over the same trusted Wi-Fi network. The model weights stay on the Redmi; the client does not download or run a model.

## Host responsibilities

- Download and store one small quantized model locally.
- Load the model into the native inference runtime.
- Start an authenticated HTTP service on port 8765 only after the user presses **Start server**.
- Keep the service alive with a foreground notification while it is running.
- Stop inference and release native resources when the host is stopped.

## Client contract

- Health check: `GET /health`
- Chat: `POST /v1/chat/completions`
- Authentication: `Authorization: Bearer <host token>`
- Chat body accepts either `{"prompt":"..."}` or an OpenAI-style `{"messages":[{"role":"user","content":"..."}]}`.
- This initial API returns a complete response; streaming and conversation persistence are later improvements.

## Safety and privacy boundaries

- No cloud inference endpoint.
- No remote file-system, shell, or arbitrary command endpoint.
- Token is generated per installation and must be shared intentionally with the client.
- Use only on a trusted private Wi-Fi network. The initial HTTP transport is not encrypted; do not expose the port to the public internet or use it on untrusted networks.
- Only one model is loaded on the host.

## Remaining work

1. Add a client connection screen and HTTP client in the same APK.
2. Add a pairing flow so the host address and token can be transferred safely.
3. Verify foreground-service behavior and inference on Android 10 / Snapdragon 636.
4. Measure memory, heat, battery use and response speed on the actual Redmi.
5. Add streaming only after basic request/response is stable.
