package ai.novamp.app

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.UUID

/**
 * Novamp Host's first chat-first interface.
 * Chat persistence and explicit local document import work without network access.
 * AI model inference is not connected yet.
 */
class MainActivity : Activity() {
    private lateinit var conversationStore: ConversationStore
    private lateinit var documentStore: DocumentLibraryStore
    private val conversations = mutableListOf<SavedConversation>()
    private val messages = mutableListOf<ChatMessage>()
    private val pendingFiles = mutableListOf<File>()
    private var activeId: String = UUID.randomUUID().toString()
    private var drawerOpen = false

    private lateinit var root: LinearLayout
    private lateinit var drawer: LinearLayout
    private lateinit var messageArea: LinearLayout
    private lateinit var messageScroll: ScrollView
    private lateinit var composer: EditText
    private lateinit var attachmentLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        conversationStore = ConversationStore(this)
        documentStore = DocumentLibraryStore(this)
        conversations.addAll(conversationStore.load())
        buildScreen()
        renderMessages()
    }

    private fun buildScreen() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFAFAFC.toInt())
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(16), dp(8))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        top.addView(actionButton("☰") { toggleDrawer() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(TextView(this).apply {
            text = "Novamp"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF17243A.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        top.addView(actionButton("+") { startNewChat() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top, matchWrap())

        drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(0xFFF0F2F7.toInt())
        }
        root.addView(drawer, matchWrap())

        messageScroll = ScrollView(this).apply { isFillViewport = true }
        messageArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(22), dp(16), dp(18))
        }
        messageScroll.addView(messageArea)
        root.addView(messageScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val composerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        attachmentLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF526078.toInt())
            visibility = View.GONE
        }
        composerPanel.addView(attachmentLabel, matchWrap())

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        row.addView(actionButton("＋") { chooseFiles() }, LinearLayout.LayoutParams(dp(48), dp(52)))
        composer = EditText(this).apply {
            hint = "Message Novamp"
            textSize = 16f
            minLines = 1
            maxLines = 4
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xFFF0F2F6.toInt())
        }
        row.addView(composer, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(actionButton("↑") { sendMessage() }, LinearLayout.LayoutParams(dp(52), dp(52)))
        composerPanel.addView(row, matchWrap())
        root.addView(composerPanel, matchWrap())

        setContentView(root)
        renderDrawer()
    }

    private fun toggleDrawer() {
        drawerOpen = !drawerOpen
        drawer.visibility = if (drawerOpen) View.VISIBLE else View.GONE
        if (drawerOpen) renderDrawer()
    }

    private fun renderDrawer() {
        drawer.removeAllViews()
        drawer.addView(TextView(this).apply {
            text = "Saved chats"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF17243A.toInt())
            setPadding(0, 0, 0, dp(10))
        }, matchWrap())

        if (conversations.isEmpty()) {
            drawer.addView(TextView(this).apply {
                text = "Your saved conversations will appear here."
                textSize = 14f
                setTextColor(0xFF68758A.toInt())
            }, matchWrap())
        } else {
            conversations.asReversed().forEach { conversation ->
                val item = Button(this).apply {
                    text = conversation.title
                    textSize = 14f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    isAllCaps = false
                    setOnClickListener { openConversation(conversation.id) }
                }
                drawer.addView(item, matchWrap())
            }
        }
    }

    private fun startNewChat() {
        persistCurrent()
        activeId = UUID.randomUUID().toString()
        messages.clear()
        pendingFiles.clear()
        updateAttachmentLabel()
        drawerOpen = false
        drawer.visibility = View.GONE
        renderMessages()
    }

    private fun openConversation(id: String) {
        persistCurrent()
        val selected = conversations.firstOrNull { it.id == id } ?: return
        activeId = selected.id
        messages.clear()
        messages.addAll(selected.messages)
        pendingFiles.clear()
        updateAttachmentLabel()
        drawerOpen = false
        drawer.visibility = View.GONE
        renderMessages()
    }

    private fun sendMessage() {
        val text = composer.text.toString().trim()
        if (text.isBlank() && pendingFiles.isEmpty()) return
        val attachmentNames = pendingFiles.map { it.name }
        val userText = if (text.isBlank()) "Please look at these attached files." else text
        messages.add(ChatMessage("user", userText, attachmentNames))

        if (pendingFiles.isNotEmpty()) {
            val command = DocumentIntentParser.parse(text)
            if (command.shouldSave) {
                val savedNames = mutableListOf<String>()
                pendingFiles.forEach { file ->
                    runCatching {
                        savedNames.add(documentStore.saveToLibrary(file, command.requestedName).displayName)
                    }.onFailure {
                        savedNames.add("Could not save ${file.name}")
                    }
                }
                messages.add(ChatMessage("assistant",
                    "Saved to your phone's Novamp library: ${savedNames.joinToString(", ")}.",
                    agentName = AgentCatalog.get(AgentId.SCHOLAR).displayName))
            } else {
                messages.add(ChatMessage("assistant",
                    "The file(s) are attached to this conversation. They have not been added to your permanent library. " +
                    "You can ask me to save them whenever you want.",
                    agentName = AgentCatalog.get(AgentId.CORE).displayName))
            }
            pendingFiles.clear()
        } else {
            messages.add(ChatMessage("assistant",
                "Your message is saved in this conversation. The local AI model is not connected yet, so I cannot answer it with AI at this stage."))
        }

        composer.setText("")
        updateAttachmentLabel()
        persistCurrent()
        renderMessages()
    }

    private fun chooseFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQUEST_FILES)
    }

    @Deprecated("Uses the compatible activity result API for the Android 9–11 target.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_FILES || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.data?.let(uris::add)
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) uris.add(clip.getItemAt(index).uri)
        }
        uris.distinct().forEach { uri ->
            runCatching {
                val name = queryDisplayName(uri) ?: "attachment-${pendingFiles.size + 1}"
                pendingFiles.add(documentStore.stage(uri, name))
            }
        }
        updateAttachmentLabel()
    }

    private fun queryDisplayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) cursor.getString(0) else null
        } finally {
            cursor?.close()
        }
    }

    private fun updateAttachmentLabel() {
        attachmentLabel.text = if (pendingFiles.isEmpty()) "" else
            "Attached: " + pendingFiles.joinToString { it.name }
        attachmentLabel.visibility = if (pendingFiles.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderMessages() {
        messageArea.removeAllViews()
        if (messages.isEmpty()) {
            messageArea.addView(TextView(this).apply {
                text = "What would you like to work on?"
                textSize = 25f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF17243A.toInt())
                setPadding(0, dp(54), 0, dp(12))
            }, matchWrap())
            messageArea.addView(TextView(this).apply {
                text = "Chat with Novamp. Attach files using the plus button."
                textSize = 14f
                setTextColor(0xFF68758A.toInt())
            }, matchWrap())
        }
        messages.forEach { message ->
            val bubble = TextView(this).apply {
                text = buildString {
                    if (message.role == "assistant" && message.agentName != null) {
                        append(message.agentName)
                        append(" has answered\\n\\n")
                    }
                    append(message.text)
                    if (message.attachmentNames.isNotEmpty()) {
                        append("\n\n")
                        append(message.attachmentNames.joinToString("\n") { "📎 $it" })
                    }
                }
                textSize = 15f
                setTextColor(if (message.role == "user") 0xFF17243A.toInt() else 0xFF26364D.toInt())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundColor(if (message.role == "user") 0xFFE8EDF8.toInt() else 0xFFF0F2F5.toInt())
            }
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (message.role == "user") Gravity.END else Gravity.START
                setPadding(0, dp(5), 0, dp(5))
                addView(bubble, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { width = (resources.displayMetrics.widthPixels * 0.82f).toInt() })
            }
            messageArea.addView(wrapper, matchWrap())
        }
        messageScroll.post { messageScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun persistCurrent() {
        if (messages.isEmpty()) return
        val firstUserText = messages.firstOrNull { it.role == "user" }?.text ?: "New chat"
        val title = firstUserText.take(42).ifBlank { "New chat" }
        val item = SavedConversation(activeId, title, messages.toList())
        val index = conversations.indexOfFirst { it.id == activeId }
        if (index >= 0) conversations[index] = item else conversations.add(item)
        conversationStore.save(conversations)
        if (::drawer.isInitialized) renderDrawer()
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 20f
        isAllCaps = false
        setPadding(0, 0, 0, 0)
        setOnClickListener { action() }
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_FILES = 410
    }
}
