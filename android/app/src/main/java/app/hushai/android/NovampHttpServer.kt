package app.hushai.android

import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** One chat request as the host will execute it. */
data class HostRequest(
    val agent: NovampAgent,
    val history: List<Pair<String, String>>,
    val userMessage: String
)

/**
 * Small authenticated, local-network API. It intentionally exposes no file or shell endpoints.
 *
 * [answer] runs the request on the host's model. The reply reports the agent that actually ran,
 * so a client can never label a reply with a specialist that did not execute.
 */
class NovampHttpServer(
    private val hostPin: String,
    private val modelTier: String,
    private val answer: suspend (HostRequest) -> String
) : NanoHTTPD(BIND_ADDRESS, PORT) {

    companion object {
        const val PORT = 8765
        const val BIND_ADDRESS = "0.0.0.0"
        /** Keeps prompt + system + reply inside the 2048-token context the host loads. */
        const val MAX_PROMPT_CHARS = 6000
        /** Hard cap checked before NanoHTTPD parses/copies the JSON body. */
        const val MAX_REQUEST_BODY_BYTES = 64 * 1024
        private const val MAX_HISTORY_TURNS = 4
        private const val MAX_HISTORY_CHARS = 600
    }

    override fun serve(session: IHTTPSession): Response {
        // Constant-time comparison: the presented PIN must not leak how many
        // leading characters matched. Kept from the long-token design.
        val expected = "Bearer $hostPin".toByteArray(Charsets.UTF_8)
        val presented = session.headers["authorization"].orEmpty().toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expected, presented)) {
            return json(Response.Status.UNAUTHORIZED, "A valid Novamp host PIN is required")
        }
        if (session.method == Method.GET && session.uri == "/health") {
            return newFixedLengthResponse(Response.Status.OK, "application/json", JSONObject()
                .put("service", "novamp-local-ai")
                .put("status", "ready")
                .put("model_tier", modelTier)
                .toString())
        }
        if (session.method != Method.POST || session.uri != "/v1/chat/completions") {
            return json(Response.Status.NOT_FOUND, "Endpoint not found")
        }
        // Reject oversized or unbounded bodies before parseBody allocates the request payload.
        val declaredLength = session.headers["content-length"]?.toLongOrNull()
        if (declaredLength == null) {
            return json(Response.Status.LENGTH_REQUIRED, "Content-Length is required")
        }
        if (declaredLength < 0 || declaredLength > MAX_REQUEST_BODY_BYTES) {
            return json(Response.Status.PAYLOAD_TOO_LARGE, "Request body exceeds the 64 KiB limit")
        }
        return try {
            val files = HashMap<String, String>()
            session.parseBody(files)
            val rawBody = files["postData"] ?: "{}"
            if (rawBody.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BODY_BYTES) {
                return json(Response.Status.PAYLOAD_TOO_LARGE, "Request body exceeds the 64 KiB limit")
            }
            val body = JSONObject(rawBody)
            val turns = parseTurns(body)
            val last = turns.lastOrNull()
            if (last == null || last.first != "user") {
                return json(Response.Status.BAD_REQUEST, "A non-empty prompt or messages array ending in a user message is required")
            }
            if (last.second.length > MAX_PROMPT_CHARS) {
                return json(Response.Status.PAYLOAD_TOO_LARGE, "User message is too large. Keep it under 6,000 characters.")
            }
            val request = HostRequest(
                agent = NovampAgent.fromWireId(body.optString("novamp_agent", null)),
                history = turns.dropLast(1).takeLast(MAX_HISTORY_TURNS)
                    .map { (role, content) -> role to content.take(MAX_HISTORY_CHARS) },
                userMessage = last.second.take(MAX_PROMPT_CHARS)
            )
            val reply = runBlocking { answer(request) }
            newFixedLengthResponse(
                Response.Status.OK,
                "application/json; charset=utf-8",
                JSONObject().put("id", "novamp-local").put("object", "chat.completion")
                    .put("model", "novamp-$modelTier")
                    .put("choices", JSONArray().put(JSONObject()
                        .put("index", 0)
                        .put("message", JSONObject().put("role", "assistant").put("content", reply))
                        .put("finish_reason", "stop")))
                    .put("novamp", JSONObject()
                        .put("executed_on", "host")
                        .put("executed_agent", request.agent.wireId)
                        .put("agent_name", request.agent.displayName)
                        .put("model_tier", modelTier))
                    .toString()
            )
        } catch (error: ModelBusyException) {
            json(Response.Status.SERVICE_UNAVAILABLE, error.message ?: "Host is busy")
        } catch (error: Exception) {
            json(Response.Status.INTERNAL_ERROR, error.message ?: "Inference failed")
        }
    }

    /**
     * Reads user/assistant turns from either {"messages":[...]} or {"prompt":"..."}.
     * Client-supplied system messages are ignored: the host's own instructions always apply.
     */
    private fun parseTurns(body: JSONObject): List<Pair<String, String>> {
        val messages = body.optJSONArray("messages")
        val turns = ArrayList<Pair<String, String>>()
        if (messages != null) {
            for (index in 0 until messages.length()) {
                val message = messages.optJSONObject(index) ?: continue
                val role = message.optString("role")
                val content = message.optString("content").trim()
                if ((role == "user" || role == "assistant") && content.isNotEmpty()) turns.add(role to content)
            }
        } else {
            val prompt = body.optString("prompt").trim()
            if (prompt.isNotEmpty()) turns.add("user" to prompt)
        }
        return turns
    }

    private fun json(status: Response.IStatus, message: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", JSONObject().put("error", message).toString())
}

/**
 * The exact ChatML prompt the host executes. The system text names the agent whose instruction
 * is really applied, so the reply label matches the execution.
 */
internal fun buildHostPrompt(agent: NovampAgent, history: List<Pair<String, String>>, userMessage: String): String = buildString {
    append("<|im_start|>system\n")
    append("You are Novamp, a private assistant running on a Novamp host phone. ")
    append(agent.instruction).append(' ')
    append("No data leaves this phone. You work offline with no internet access, so never claim live information. ")
    append("Respond in the user's language. Be concise.\n/no_think<|im_end|>\n")
    for ((role, content) in history) append("<|im_start|>$role\n$content<|im_end|>\n")
    append("<|im_start|>user\n$userMessage<|im_end|>\n")
    append("<|im_start|>assistant\n")
}

/** Removes reasoning blocks and chat-control tokens that may appear in raw model output. */
internal fun cleanHostAnswer(raw: String): String =
    raw.replace(Regex("(?s)<think>.*?</think>"), "")
        .replace(Regex("<\\|im_end\\|>|<\\|im_start\\|>|<\\|endoftext\\|>|</s>"), "")
        .trim()
