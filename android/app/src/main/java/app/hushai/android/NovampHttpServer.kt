package app.hushai.android

import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/** Small authenticated, local-network API. It intentionally exposes no file or shell endpoints. */
class NovampHttpServer(
    private val accessToken: String,
    private val generate: (String) -> String
) : NanoHTTPD("0.0.0.0", 8765) {

    override fun serve(session: IHTTPSession): Response {
        if (session.method == Method.GET && session.uri == "/health") {
            return newFixedLengthResponse(Response.Status.OK, "application/json", JSONObject()
                .put("service", "novamp-local-ai")
                .put("status", "ready")
                .toString())
        }
        if (session.method != Method.POST || session.uri != "/v1/chat/completions") {
            return json(Response.Status.NOT_FOUND, "Endpoint not found")
        }
        val authorization = session.headers["authorization"].orEmpty()
        if (authorization != "Bearer $accessToken") {
            return json(Response.Status.UNAUTHORIZED, "A valid Novamp host token is required")
        }

        return try {
            val files = HashMap<String, String>()
            session.parseBody(files)
            val body = JSONObject(files["postData"] ?: "{}")
            val messages = body.optJSONArray("messages")
            val prompt = if (messages != null && messages.length() > 0) {
                (0 until messages.length()).mapNotNull { index ->
                    messages.optJSONObject(index)?.let { it.optString("content") }
                }.joinToString("\n")
            } else body.optString("prompt")
            if (prompt.isBlank()) return json(Response.Status.BAD_REQUEST, "A non-empty prompt or messages array is required")
            val answer = generate(prompt)
            newFixedLengthResponse(
                Response.Status.OK,
                "application/json; charset=utf-8",
                JSONObject().put("id", "novamp-local").put("object", "chat.completion")
                    .put("choices", org.json.JSONArray().put(JSONObject()
                        .put("index", 0)
                        .put("message", JSONObject().put("role", "assistant").put("content", answer))
                        .put("finish_reason", "stop")))
                    .toString()
            )
        } catch (error: Exception) {
            json(Response.Status.INTERNAL_ERROR, error.message ?: "Inference failed")
        }
    }

    private fun json(status: Response.IStatus, message: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", JSONObject().put("error", message).toString())
}
