package app.hushai.android

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** A host reply. [executedAgentName] is null when the host did not report which agent ran. */
data class RemoteReply(val content: String, val executedAgentName: String?)

/**
 * Normalizes whatever the user typed/pasted for a Novamp host address into one canonical
 * base URL (`http://<host>:8765`, no trailing slash, no endpoint path).
 *
 * Accepted inputs include `192.168.1.10:8765`, `192.168.1.10`, `http://192.168.1.10:8765/`,
 * `http://192.168.1.10:8765/health`, and the same with surrounding whitespace. A missing
 * scheme defaults to `http://` and a missing port defaults to [NovampHttpServer.PORT], so a
 * bare IP:port can never fail later with "no protocol". Anything else (https, credentials,
 * a non-Navamp port, a query string) is rejected with a message the UI can show as-is:
 * the host is a plain-HTTP LAN service and those forms would silently mislead the user.
 *
 * Pure string/URI logic (no Android classes) so it is unit-testable on the JVM.
 */
object NovampHostUrl {

    /** Endpoint paths users commonly paste by mistake; stripped back down to the base. */
    private val endpointSuffixes = listOf("/health", "/v1/chat/completions")

    /**
     * @return canonical `http://host:8765` base URL (never a trailing slash).
     * @throws IllegalArgumentException with a user-facing message when [raw] cannot be a host.
     */
    fun normalize(raw: String): String {
        var text = raw.trim()
        require(text.isNotEmpty()) { "Enter the host address shown on the Redmi, for example 192.168.1.10:8765" }
        require(text.none { it.isWhitespace() }) { "Host address must not contain spaces. Example: 192.168.1.10:8765" }

        if (text.startsWith("//")) text = "http:$text"
        else if (!text.contains("://")) text = "http://$text"

        val uri = try {
            URI(text)
        } catch (error: Exception) {
            throw IllegalArgumentException("That host address is not valid. Example: 192.168.1.10:8765", error)
        }
        require(uri.scheme.equals("http", ignoreCase = true)) {
            "Use the local Novamp host address over http, for example http://192.168.1.10:8765"
        }
        require(uri.userInfo == null) { "Remove the username/password from the host address." }
        require(uri.rawQuery == null && uri.rawFragment == null) {
            "Remove the ?query or #part from the host address; only host and port belong there."
        }
        val host = uri.host
        require(!host.isNullOrBlank()) { "That host address has no host name or IP. Example: 192.168.1.10:8765" }
        val port = if (uri.port == -1) NovampHttpServer.PORT else uri.port
        require(port == NovampHttpServer.PORT) {
            "Use the Novamp host port ${NovampHttpServer.PORT}, for example http://192.168.1.10:${NovampHttpServer.PORT}"
        }

        var path = uri.rawPath.orEmpty().trimEnd('/')
        for (suffix in endpointSuffixes) {
            if (path.endsWith(suffix)) path = path.removeSuffix(suffix).trimEnd('/')
        }
        require(path.isEmpty()) {
            "Use only the host address without a path, for example http://192.168.1.10:${NovampHttpServer.PORT}"
        }
        val hostPart = if (host.contains(':')) "[$host]" else host
        return "http://$hostPart:$port"
    }

    /** Full URL for [path] under the normalized base, e.g. `endpoint(url, "/health")`. */
    fun endpoint(baseRaw: String, path: String): String =
        normalize(baseRaw) + "/" + path.trimStart('/')

    /** Display form of a bare IP/host for the Host dialog (always the full address). */
    fun displayAddress(host: String, port: Int = NovampHttpServer.PORT): String =
        normalize("http://$host:$port")
}

/** Client for a Novamp host running on another phone on the same trusted Wi-Fi. */
object NovampHttpClient {
    fun checkHost(baseUrl: String, token: String): String {
        require(token.isNotBlank()) { "Enter the access token displayed by the Redmi host." }
        val connection = open(NovampHostUrl.endpoint(baseUrl, "/health"), token)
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
        val connection = open(NovampHostUrl.endpoint(baseUrl, "/v1/chat/completions"), token)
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
        // Last line of defense: callers pass a normalized endpoint, but re-validate so a
        // future caller can never reintroduce a scheme-less URL here ("no protocol").
        val parsed = try {
            URL(url)
        } catch (error: Exception) {
            throw IllegalArgumentException("That host address is not valid. Example: 192.168.1.10:8765", error)
        }
        require(parsed.protocol == "http" && parsed.port == NovampHttpServer.PORT) { "Use the local Novamp host address, for example http://192.168.1.10:${NovampHttpServer.PORT}" }
        return (parsed.openConnection() as HttpURLConnection).apply {
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            useCaches = false
        }
    }
}
