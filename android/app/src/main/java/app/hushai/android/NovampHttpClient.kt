package app.hushai.android

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A host reply. [executedAgentName] is null when the host did not report which agent ran. */
data class RemoteReply(val content: String, val executedAgentName: String?)

/** Client for a Novamp host running on another phone on the same trusted Wi-Fi. */
object NovampHttpClient {
    fun checkHost(baseUrl: String, token: String): String {
        require(token.isNotBlank()) { "Enter the access token displayed by the Redmi host." }
        val connection = open(baseUrl.trimEnd('/') + "/health", token)
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Host returned HTTP $code")
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (json.optString("service") != "novamp-local-ai" || json.optString("status") != "ready") throw IllegalStateException("This does not look like a ready Novamp AI host")
            return "Connected"
        } finally { connection.disconnect() }
    }

    /**
     * Sends [prompt] and asks the host to run [agent]. The returned [RemoteReply.executedAgentName]
     * comes from the host's response, i.e. the agent that really ran, not the one requested.
     */
    fun complete(baseUrl: String, token: String, prompt: String, agent: NovampAgent): RemoteReply {
        val connection = open(baseUrl.trimEnd('/') + "/v1/chat/completions", token)
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 15000
            connection.readTimeout = 180000
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("prompt", prompt).put("novamp_agent", agent.wireId).toString()
            connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optString("error", response) } catch (_: Exception) { response }
                throw IllegalStateException("Host error ($code): $detail")
            }
            val json = JSONObject(response)
            val content = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                .ifBlank { "The host returned an empty response." }
            // Older hosts omit this field; the client then shows no specialist name at all.
            val executed = json.optJSONObject("novamp")?.optString("agent_name").orEmpty()
            return RemoteReply(content, executed.ifBlank { null })
        } finally { connection.disconnect() }
    }

    private fun open(url: String, token: String?): HttpURLConnection {
        val parsed = URL(url)
        require(parsed.protocol == "http" && parsed.port == 8765) { "Use the local Novamp host address, for example http://192.168.1.10:8765" }
        return (parsed.openConnection() as HttpURLConnection).apply {
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            useCaches = false
        }
    }
}