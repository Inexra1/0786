package ai.novamp.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(
    val role: String,
    val text: String,
    val attachmentNames: List<String> = emptyList(),
    val agentName: String? = null
)

data class SavedConversation(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>
)

/** Small private local store; no account or network service is involved. */
class ConversationStore(context: Context) {
    private val prefs = context.getSharedPreferences("novamp_conversations", Context.MODE_PRIVATE)

    fun load(): List<SavedConversation> {
        val raw = prefs.getString("conversations", "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val messagesJson = item.optJSONArray("messages") ?: JSONArray()
                    val messages = buildList {
                        for (j in 0 until messagesJson.length()) {
                            val message = messagesJson.getJSONObject(j)
                            val namesJson = message.optJSONArray("attachments") ?: JSONArray()
                            val names = buildList {
                                for (k in 0 until namesJson.length()) add(namesJson.optString(k))
                            }
                            add(ChatMessage(message.optString("role"), message.optString("text"), names, message.optString("agentName").takeIf { it.isNotBlank() }))
                        }
                    }
                    add(SavedConversation(item.optString("id"), item.optString("title"), messages))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(conversations: List<SavedConversation>) {
        val array = JSONArray()
        conversations.forEach { conversation ->
            val messages = JSONArray()
            conversation.messages.forEach { message ->
                val names = JSONArray()
                message.attachmentNames.forEach { name -> names.put(name) }
                messages.put(JSONObject().put("role", message.role)
                    .put("text", message.text).put("attachments", names).put("agentName", message.agentName ?: ""))
            }
            array.put(JSONObject().put("id", conversation.id)
                .put("title", conversation.title).put("messages", messages))
        }
        prefs.edit().putString("conversations", array.toString()).apply()
    }
}
