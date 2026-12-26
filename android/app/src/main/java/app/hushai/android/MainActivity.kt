package app.hushai.android

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import app.hushai.android.ui.theme.OfflineAITheme
import androidx.compose.runtime.collectAsState
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Message(val content: String, val isUser: Boolean, val isStreaming: Boolean = false, val mediaIds: List<String> = emptyList())

/** Retains an explicit marker when OCR/PDF extraction exceeds the handoff budget. */
private fun boundedDocumentContext(raw: String, maxChars: Int): Pair<String, Boolean> {
    if (raw.length <= maxChars) return raw to false
    val notice = "\n[Notice: extracted document text was truncated to $maxChars characters; additional content was omitted.]"
    return raw.take(maxChars) + notice to true
}

/** Attachment staged as a chip before send; its file already lives in the vault. */
private data class PendingAttachment(
    val ref: MediaRef,
    val extractedText: String?,
    val status: String
)

private fun attachmentEmoji(ref: MediaRef): String = when {
    ref.mimeType.startsWith("image/") -> "🖼️"
    ref.mimeType == "application/pdf" || ref.displayName.endsWith(".pdf", true) -> "📄"
    else -> "📎"
}

private fun isUsableExtractedText(text: String?): Boolean =
    !text.isNullOrBlank() && !text.startsWith("⚠️") && !text.startsWith("Error") &&
        !text.startsWith("Could not") && text != "[OCR_NEEDED]"

/**
 * Extracts (bounded) text from a vault file by media reference — never from a picker
 * URI. Returns the text (or null when nothing readable was found) and the page count
 * for PDFs. Must be called off the main thread by the caller or via its IO context.
 */
private suspend fun extractVaultText(context: Context, ref: MediaRef, maxChars: Int): Pair<String?, Int> =
    withContext(Dispatchers.IO) {
        val file = NovampMediaVault.fileFor(context, ref)
        val isPdf = ref.mimeType == "application/pdf" || ref.displayName.endsWith(".pdf", true)
        val pages = if (isPdf) PdfReader.getPageCountFromFile(file) else 0
        val raw: String? = when {
            ref.mimeType.startsWith("image/") -> ImageTextReader.extractFromFile(context, file, maxChars)
            else -> {
                val extracted = PdfReader.extractFromFile(context, file, ref.mimeType)
                if (extracted == "[OCR_NEEDED]") PdfReader.extractWithOCRFromFile(file, maxChars = maxChars)
                else extracted
            }
        }
        if (isUsableExtractedText(raw)) raw to pages else null to pages
    }

/**
 * Context entries for [refs] on this turn: fresh attachments use the text extracted at
 * pick time; older conversation attachments re-read the vault (cached text first, then
 * a fresh extraction from the persisted file) so follow-up messages stay readable.
 */
private suspend fun vaultContextEntries(
    context: Context,
    refs: List<MediaRef>,
    fresh: List<PendingAttachment>,
    maxCharsPerFile: Int
): List<Pair<MediaRef, String?>> = withContext(Dispatchers.IO) {
    refs.map { ref ->
        val text = fresh.firstOrNull { it.ref.id == ref.id }?.extractedText
            ?: NovampMediaVault.cachedText(context, ref)
            ?: extractVaultText(context, ref, maxCharsPerFile).first
        ref to text
    }
}

/** Joins attachment texts under a total character budget, with a truncation notice. */
private fun buildAttachmentContext(entries: List<Pair<MediaRef, String?>>, budgetChars: Int): String {
    val usable = entries.filter { isUsableExtractedText(it.second) }
    if (usable.isEmpty()) return ""
    return buildString {
        var remaining = budgetChars
        var truncated = false
        for ((ref, text) in usable) {
            val header = "[Attached file: ${ref.displayName} (media ${ref.id})]\n"
            if (remaining <= header.length) { truncated = true; break }
            val slice = text!!.take(remaining - header.length)
            append(header).append(slice).append("\n\n")
            remaining -= header.length + slice.length
            if (slice.length < text.length) truncated = true
            if (remaining <= 0) { truncated = true; break }
        }
        if (truncated) append("[Notice: attachment text was truncated to fit the model context budget.]")
    }.trim()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Crash logging — saves to prefs, user can send via Settings
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val prefs = getSharedPreferences("offlineai", MODE_PRIVATE)
                val log = prefs.getString("crash_log", "") ?: ""
                val entry = "[${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}] ${throwable.message}\n${throwable.stackTraceToString().take(500)}\n---\n"
                prefs.edit().putString("crash_log", (entry + log).take(5000)).apply()
            } catch (_: Exception) {}
            defaultHandler?.uncaughtException(thread, throwable)
        }
        setContent {
            OfflineAITheme {
                val context = LocalContext.current
                val prefs = context.getSharedPreferences("offlineai", Context.MODE_PRIVATE)
                var screen by remember { mutableStateOf(
                    when {
                        !prefs.getBoolean("onboarded", false) -> "onboarding"
                        !prefs.getBoolean("model_selected", false) -> "model"
                        else -> "chat"
                    }
                ) }
                val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                actManager.getMemoryInfo(memInfo)
                val deviceRam = (memInfo.totalMem / (1024 * 1024 * 1024)).toInt()
                ModelRuntime.configureForDevice(memInfo.totalMem / (1024 * 1024))

                val llmEngine = remember { LLMEngine(context) }
                var selectedTier by remember { mutableStateOf(prefs.getString("model_tier", "smart") ?: "smart") }
                val downloadState by llmEngine.downloadState.collectAsState()
                val coroutineScope = rememberCoroutineScope()

                when (screen) {
                    "onboarding" -> OnboardingScreen(onGetStarted = {
                        prefs.edit().putBoolean("onboarded", true).apply()
                        screen = "model"
                    })
                    "model" -> ModelSelectionScreen(deviceRam = deviceRam, onConnectToHost = { screen = "chat" }, onModelSelected = { tier ->
                        selectedTier = tier
                        prefs.edit().putString("model_tier", tier).apply()
                        if (llmEngine.isModelDownloaded(tier)) {
                            prefs.edit().putBoolean("model_selected", true).apply()
                            screen = "chat"
                        } else {
                            screen = "download"
                        }
                    })
                    "download" -> DownloadScreen(
                        tierId = selectedTier,
                        downloadState = downloadState,
                        onStartDownload = { coroutineScope.launch { llmEngine.downloadModel(selectedTier) } },
                        onComplete = {
                            prefs.edit().putBoolean("model_selected", true).apply()
                            screen = "chat"
                        },
                        onCancel = {
                            llmEngine.cancelDownload(selectedTier)
                            screen = "model"
                        }
                    )
                    else -> ChatScreen(llmEngine = llmEngine, modelTier = selectedTier, deviceRam = deviceRam, onSwitchModel = { tier -> selectedTier = tier; prefs.edit().putString("model_tier", tier).apply(); if (!llmEngine.isModelDownloaded(tier)) { screen = "download" } })
                }
            }
        }
    }
}


/** Short label for the top bar; only "Hosting" once the host is actually serving. */
fun hostStatusLabel(status: HostStatus): String = when (status) {
    is HostStatus.Stopped -> "Host"
    is HostStatus.Starting -> "Starting…"
    is HostStatus.Loading -> "Loading…"
    is HostStatus.Ready -> "Hosting"
    is HostStatus.Failed -> "Host failed"
}

fun hostStatusDetail(status: HostStatus): String = when (status) {
    is HostStatus.Stopped -> "Stopped"
    is HostStatus.Starting -> "Starting…"
    is HostStatus.Loading -> "Loading ${status.modelName} into memory…"
    is HostStatus.Ready -> "Ready at ${status.address}"
    is HostStatus.Failed -> "Failed"
}

fun detectInstalledApps(context: Context): String {
    val apps = mapOf(
        "com.google.android.apps.maps" to "Google Maps",
        "com.whatsapp" to "WhatsApp",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.translate" to "Google Translate",
        "com.google.android.calendar" to "Google Calendar",
        "org.thoughtcrime.securesms" to "Signal"
    )
    val installed = apps.filter { (pkg, _) ->
        try { context.packageManager.getPackageInfo(pkg, 0); true }
        catch (_: Exception) { false }
    }.values
    return if (installed.isEmpty()) "" else "Installed apps: ${installed.joinToString(", ")}."
}

fun parseMarkdown(text: String): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        val linkPattern = Regex("""(geo:[^\s]+|tel:[^\s]+|mailto:[^\s]+|https://wa\.me/[^\s]+)""")
        while (i < text.length) {
            // Check for links first
            val linkMatch = linkPattern.find(text, i)
            if (linkMatch != null && linkMatch.range.first == i) {
                val url = linkMatch.value
                pushStringAnnotation("URL", url)
                withStyle(SpanStyle(color = Color(0xFF6C63FF), fontWeight = FontWeight.Medium)) {
                    val display = when {
                        url.startsWith("geo:") -> "📍 Open in Maps"
                        url.startsWith("tel:") -> "📞 ${url.removePrefix("tel:")}"
                        url.startsWith("mailto:") -> "✉️ ${url.removePrefix("mailto:")}"
                        url.startsWith("https://wa.me/") -> "💬 WhatsApp"
                        else -> url
                    }
                    append(display)
                }
                pop()
                i = linkMatch.range.last + 1
                continue
            }
            when {
                i + 1 < text.length && text[i] == '*' && text[i + 1] == '*' -> {
                    val end = text.indexOf("**", i + 2)
                    if (end != -1) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                    } else { append(text[i]); i++ }
                }
                i == 0 && text[i] == '-' && i + 1 < text.length && text[i + 1] == ' ' -> {
                    append("  •  "); i += 2
                }
                i > 0 && text[i - 1] == '\n' && text[i] == '-' && i + 1 < text.length && text[i + 1] == ' ' -> {
                    append("  •  "); i += 2
                }
                else -> { append(text[i]); i++ }
            }
        }
    }
}


@Composable
fun ActionButtons(actions: List<DetectedAction>) {
    if (actions.isEmpty()) return
    val context = LocalContext.current
    Column(modifier = Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        actions.forEach { action ->
            Surface(
                onClick = {
                    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.uri))) }
                    catch (_: Exception) { Toast.makeText(context, "No app found", Toast.LENGTH_SHORT).show() }
                },
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF6C63FF).copy(alpha = 0.1f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(action.label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Color(0xFF6C63FF), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ChatScreen(llmEngine: LLMEngine, modelTier: String = "smart", deviceRam: Int = 8, onSwitchModel: (String) -> Unit = {}) {
    val chatContext = LocalContext.current
    val installedApps = remember { detectInstalledApps(chatContext) }
    var messages by remember { mutableStateOf(listOf<Message>()) }
    var inputText by remember { mutableStateOf("") }
    var isGenerating by remember { mutableStateOf(false) }
    var currentEngine by remember { mutableStateOf<InferenceEngineV2?>(null) }
    val convoDB = remember { ConversationDB(chatContext) }
    var currentConvoId by remember { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var savedConvos by remember { mutableStateOf(convoDB.loadAll()) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var showModelMenu by remember { mutableStateOf(false) }
    var showHostDialog by remember { mutableStateOf(false) }
    var showConnectDialog by remember { mutableStateOf(false) }
    var remoteHostUrl by remember {
        val stored = chatContext.getSharedPreferences("offlineai", Context.MODE_PRIVATE).getString("remote_host_url", "") ?: ""
        mutableStateOf(runCatching { NovampHostUrl.normalize(stored) }.getOrDefault(stored))
    }
    var remoteHostPin by remember {
        val pinPrefs = chatContext.getSharedPreferences("offlineai", Context.MODE_PRIVATE)
        val storedPin = pinPrefs.getString("remote_host_pin", null) ?: pinPrefs.getString("remote_host_token", "") ?: ""
        mutableStateOf(runCatching { NovampHostPin.requireValidPin(storedPin) }.getOrDefault(""))
    }
    var remoteConnected by remember { mutableStateOf(false) }
    val hostStatus by AiHostService.status.collectAsState()
    // Staged attachments (chips above the input, cleared on send) and the vault media
    // that stays attached to this conversation so later turns can re-read it by media id.
    var pendingAttachments by remember { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var conversationAttachments by remember { mutableStateOf<List<MediaRef>>(emptyList()) }
    val isBudget = deviceRam <= 5
    val docCharBudget = if (isBudget) 5000 else 10000
    // Permanent '+' picker: every pick is copied into the Novamp media vault first
    // (never kept as an ephemeral picker URI), PDFs are auto-renamed from their first
    // heading, text is extracted from the vault copy, and a chip is staged for send.
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                for (uri in uris) {
                    var pickedName = "document"
                    try {
                        chatContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (idx >= 0) pickedName = cursor.getString(idx) ?: pickedName
                            }
                        }
                    } catch (_: Exception) {}
                    pickedName = pickedName.substringAfterLast("/").substringAfterLast(":").ifBlank { "document" }
                    val mimeType = chatContext.contentResolver.getType(uri) ?: NovampMediaVault.guessMimeType(pickedName)
                    val importing = withContext(Dispatchers.IO) {
                        runCatching {
                            var ref = NovampMediaVault.importFromUri(chatContext, uri, pickedName, mimeType)
                            val (rawText, pages) = extractVaultText(chatContext, ref, docCharBudget + 1)
                            val isPdf = ref.mimeType == "application/pdf" || ref.displayName.endsWith(".pdf", true)
                            if (isPdf) {
                                var heading = PdfHeading.firstHeading(rawText?.take(4_000))
                                if (heading == null) {
                                    val page1 = PdfReader.firstPageText(chatContext, NovampMediaVault.fileFor(chatContext, ref))
                                    heading = PdfHeading.firstHeading(page1)
                                }
                                if (heading != null) {
                                    val newName = PdfHeading.sanitizeFileName(heading, ref.originalName, "pdf")
                                    if (!newName.equals(ref.displayName, ignoreCase = true)) {
                                        ref = NovampMediaVault.renameStoredFile(chatContext, ref, newName)
                                    }
                                }
                            }
                            var boundedText: String? = null
                            var truncated = false
                            if (rawText != null) {
                                val bounded = boundedDocumentContext(rawText, docCharBudget)
                                boundedText = bounded.first
                                truncated = bounded.second
                            }
                            if (boundedText != null) {
                                ref = NovampMediaVault.updateExtractedText(chatContext, ref, boundedText, pages)
                            }
                            val status = when {
                                boundedText == null -> "No readable text — saved in vault"
                                truncated -> "Text extracted (truncated for the model)"
                                else -> "Text extracted"
                            }
                            PendingAttachment(ref, boundedText, status)
                        }
                    }
                    importing.fold(
                        onSuccess = { att -> pendingAttachments = pendingAttachments + att },
                        onFailure = { error -> Toast.makeText(chatContext, error.message ?: "Could not import that file.", Toast.LENGTH_LONG).show() }
                    )
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(300.dp), drawerContainerColor = Color(0xFF1A1A2E)) {
                Spacer(Modifier.height(16.dp).statusBarsPadding())
                Button(
                    onClick = { if (!isGenerating) { messages = emptyList(); pendingAttachments = emptyList(); conversationAttachments = emptyList(); currentConvoId = java.util.UUID.randomUUID().toString(); scope.launch { drawerState.close() } } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6C63FF))
                ) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("New conversation")
                }
                // Saved conversations
                Spacer(Modifier.height(16.dp))
                if (savedConvos.isNotEmpty()) {
                    Text("Recent", modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 12.sp, color = Color.White.copy(alpha = 0.4f))
                    savedConvos.take(10).forEach { convo ->
                        Surface(
                            onClick = {
                                if (!isGenerating) {
                                    currentConvoId = convo.id
                                    messages = convo.messages
                                    pendingAttachments = emptyList()
                                    conversationAttachments = convo.messages.lastOrNull { it.mediaIds.isNotEmpty() }?.mediaIds?.mapNotNull { NovampMediaVault.get(chatContext, it) } ?: emptyList()
                                    scope.launch { drawerState.close() }
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (convo.id == currentConvoId) Color.White.copy(alpha = 0.1f) else Color.Transparent,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 1.dp)
                        ) {
                            Row(modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(convo.title, modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                                    fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                                IconButton(onClick = {
                                    convoDB.delete(convo.id)
                                    savedConvos = convoDB.loadAll()
                                    if (currentConvoId == convo.id) { messages = emptyList(); pendingAttachments = emptyList(); conversationAttachments = emptyList(); currentConvoId = java.util.UUID.randomUUID().toString() }
                                }, modifier = Modifier.size(28.dp)) {
                                    Text("✕", fontSize = 12.sp, color = Color.White.copy(alpha = 0.3f))
                                }
                            }
                        }
                    }
                }
                if (savedConvos.isNotEmpty()) {
                    TextButton(onClick = {
                        savedConvos.forEach { convoDB.delete(it.id) }
                        savedConvos = emptyList()
                        messages = emptyList()
                        pendingAttachments = emptyList()
                        conversationAttachments = emptyList()
                        currentConvoId = java.util.UUID.randomUUID().toString()
                        scope.launch { drawerState.close() }
                    }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text("Clear all", fontSize = 12.sp, color = Color.Red.copy(alpha = 0.4f))
                    }
                }
                Spacer(Modifier.weight(1f))
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                TextButton(onClick = { uriHandler.openUri("mailto:hello@hushai.app?subject=Hush AI Feedback") },
                    modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("Send feedback", fontSize = 12.sp, color = Color.White.copy(alpha = 0.4f))
                }
                TextButton(onClick = {
                    val crashLog = chatContext.getSharedPreferences("offlineai", 0).getString("crash_log", "") ?: ""
                    if (crashLog.isBlank()) { Toast.makeText(chatContext, "No crash logs", Toast.LENGTH_SHORT).show() }
                    else { uriHandler.openUri("mailto:hello@hushai.app?subject=Hush AI Crash Log&body=${java.net.URLEncoder.encode(crashLog, "UTF-8")}") }
                }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("Send crash log", fontSize = 12.sp, color = Color.White.copy(alpha = 0.3f))
                }
                TextButton(onClick = { uriHandler.openUri("https://hushai.app/download") },
                    modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("🖥️ Also on Windows — hushai.app", fontSize = 12.sp, color = Color.White.copy(alpha = 0.3f))
                }
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("🔒", fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("100% Private", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("No data leaves this device", color = Color.White.copy(alpha = 0.4f), fontSize = 11.sp)
                    }
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Lock, "Private", tint = Color(0xFF6C63FF), modifier = Modifier.size(20.dp).drawBehind { drawCircle(color = Color(0xFF6C63FF).copy(alpha = 0.3f), radius = 24f) })
                            Spacer(Modifier.width(6.dp))
                            Text("Novamp", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.width(8.dp))
                            Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF34A853)) {
                                Text("  Private  ", fontSize = 10.sp, color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, "Menu")
                        }
                    },
                    actions = {
                        TextButton(onClick = { showHostDialog = true }) {
                            Text(hostStatusLabel(hostStatus), fontSize = 13.sp)
                        }
                        TextButton(onClick = { showConnectDialog = true }) { Text(if (remoteConnected) "Connected" else "Connect", fontSize = 13.sp) }
                        if (showConnectDialog) {
                            AlertDialog(onDismissRequest = { showConnectDialog = false }, title = { Text("Connect to Redmi AI host") },
                                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Enter the server address and the 4-digit PIN shown on the Redmi phone. Both phones must use the same Wi-Fi network.")
                                    OutlinedTextField(value = remoteHostUrl, onValueChange = { remoteHostUrl = it }, label = { Text("Host address") }, singleLine = true, placeholder = { Text("192.168.1.10:8765") })
                                    Text("Scheme and port are optional — bare IP:port works; we add http:// and :8765 when missing.", fontSize = 11.sp, color = Color.Gray)
                                    OutlinedTextField(
                                        value = remoteHostPin,
                                        onValueChange = { remoteHostPin = NovampHostPin.sanitizePinInput(it) },
                                        label = { Text("4-digit host PIN") },
                                        placeholder = { Text("0000-9999") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                        visualTransformation = PasswordVisualTransformation()
                                    )
                                } },
                                confirmButton = { TextButton(onClick = { scope.launch {
                                    try {
                                        val normalizedUrl = NovampHostUrl.normalize(remoteHostUrl)
                                        val normalizedPin = NovampHostPin.requireValidPin(remoteHostPin)
                                        withContext(Dispatchers.IO) { NovampHttpClient.checkHost(normalizedUrl, normalizedPin) }
                                        remoteHostUrl = normalizedUrl
                                        remoteHostPin = normalizedPin
                                        chatContext.getSharedPreferences("offlineai", Context.MODE_PRIVATE).edit().putString("remote_host_url", normalizedUrl).putString("remote_host_pin", normalizedPin).remove("remote_host_token").apply()
                                        remoteConnected = true; showConnectDialog = false
                                        Toast.makeText(chatContext, "Connected to Novamp host.", Toast.LENGTH_SHORT).show()
                                    } catch (error: Exception) { remoteConnected = false; Toast.makeText(chatContext, error.message ?: "Could not connect", Toast.LENGTH_LONG).show() }
                                } }) { Text("Test & connect") } },
                                dismissButton = { TextButton(onClick = {
                                    remoteConnected = false; remoteHostUrl = ""; remoteHostPin = ""
                                    chatContext.getSharedPreferences("offlineai", Context.MODE_PRIVATE).edit().remove("remote_host_url").remove("remote_host_pin").remove("remote_host_token").apply()
                                    showConnectDialog = false
                                }) { Text("Disconnect") } })
                        }
                        if (showHostDialog) {
                            val pin = remember { getOrCreateHostPin(chatContext) }
                            val ipAddress = remember { getLocalWifiIpv4(chatContext) }
                            AlertDialog(
                                onDismissRequest = { showHostDialog = false },
                                title = { Text("Novamp Wi-Fi AI Host") },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("This Redmi phone runs the AI model. A second phone on the same Wi-Fi can connect to it.")
                                        Text(if (ipAddress == "Connect to Wi-Fi") "Server: connect this phone to Wi-Fi first" else "Server: ${NovampHostUrl.displayAddress(ipAddress)}", fontWeight = FontWeight.SemiBold)
                                        Text("Host PIN: $pin", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                                        Text("On the other phone, tap Connect and enter this 4-digit PIN.")
                                        Text("Keep this PIN private. Anyone with it and access to your Wi-Fi can use the host — a 4-digit PIN can be guessed, so only pair on trusted Wi-Fi and stop hosting when you are done.")
                                        Text("API path: /v1/chat/completions")
                                        Text("Status: ${hostStatusDetail(hostStatus)}", fontWeight = FontWeight.SemiBold)
                                        val failure = hostStatus as? HostStatus.Failed
                                        if (failure != null) Text(failure.message, color = Color(0xFFB3261E), fontSize = 13.sp)
                                    }
                                },
                                confirmButton = {
                                    val canStart = hostStatus is HostStatus.Stopped || hostStatus is HostStatus.Failed
                                    TextButton(enabled = canStart, onClick = {
                                        if (!llmEngine.isModelDownloaded(modelTier)) {
                                            Toast.makeText(chatContext, "Download the selected AI model first.", Toast.LENGTH_LONG).show()
                                        } else if (ipAddress == "Connect to Wi-Fi") {
                                            Toast.makeText(chatContext, "Connect the Redmi to Wi-Fi first.", Toast.LENGTH_LONG).show()
                                        } else {
                                            val hostIntent = Intent(chatContext, AiHostService::class.java).apply {
                                                action = AiHostService.ACTION_START
                                                putExtra(AiHostService.EXTRA_TIER, modelTier)
                                            }
                                            androidx.core.content.ContextCompat.startForegroundService(chatContext, hostIntent)
                                            Toast.makeText(chatContext, "Starting Novamp Wi-Fi host…", Toast.LENGTH_SHORT).show()
                                            showHostDialog = false
                                        }
                                    }) { Text("Start server") }
                                },
                                dismissButton = {
                                    val canStop = hostStatus is HostStatus.Starting || hostStatus is HostStatus.Loading || hostStatus is HostStatus.Ready
                                    TextButton(enabled = canStop, onClick = {
                                        chatContext.stopService(Intent(chatContext, AiHostService::class.java))
                                        showHostDialog = false
                                    }) { Text("Stop server") }
                                }
                            )
                        }
                        Box {
                            TextButton(onClick = { showModelMenu = true }) {
                                val emoji = when (modelTier) { "swift" -> "⚡"; "genius" -> "🧠"; else -> "🎯" }
                                Text("$emoji ${modelTier.replaceFirstChar { it.uppercase() }}", fontSize = 13.sp)
                            }
                            DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                                MODEL_TIERS.forEach { tier ->
                                    val id = tier.id
                                    val label = "${tier.emoji} ${tier.name}"
                                    val canRun = deviceRam >= tier.minRamGB
                                    val downloaded = llmEngine.isModelDownloaded(id)
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(label, color = if (canRun) Color.Unspecified else Color.Gray.copy(alpha = 0.4f))
                                                if (modelTier == id) { Spacer(Modifier.width(8.dp)); Text("●", color = Color(0xFF34A853), fontSize = 8.sp) }
                                                if (!canRun) { Spacer(Modifier.width(8.dp)); Text("${tier.minRamGB}GB+ RAM", fontSize = 10.sp, color = Color.Red.copy(alpha = 0.5f)) }
                                                else if (!downloaded) { Spacer(Modifier.width(8.dp)); Text("↓ Download", fontSize = 11.sp, color = Color.Gray) }
                                            }
                                        },
                                        enabled = canRun,
                                        onClick = {
                                            showModelMenu = false
                                            onSwitchModel(id)
                                        }
                                    )
                                }
                            }
                        }
                    }
                )
            }
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 100.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Outlined.Lock, "Private", tint = Color(0xFF6C63FF), modifier = Modifier.size(48.dp))
                                Spacer(Modifier.height(16.dp))
                                Text("How can I help?", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(8.dp))
                                Text("Fully private. Runs on your device.", style = MaterialTheme.typography.bodyLarge, color = Color.Gray)
                                Spacer(Modifier.height(32.dp))
                                listOf("Summarize a document" to "\uD83D\uDCC4", "Help me write an email" to "\u2709\uFE0F", "Ask me anything" to "\uD83D\uDD12").forEach { (label, icon) ->
                                    Surface(onClick = { inputText = label }, shape = RoundedCornerShape(16.dp), color = Color(0xFF6C63FF).copy(alpha = 0.08f), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF6C63FF).copy(alpha = 0.15f)), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(icon, fontSize = 18.sp)
                                            Spacer(Modifier.width(12.dp))
                                            Text(label, fontSize = 14.sp, color = Color(0xFF6C63FF).copy(alpha = 0.8f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    items(messages) { msg ->
                        Column(modifier = Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
                            Text(
                                text = if (msg.isUser) "You" else "Hush AI",
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = if (msg.isUser) MaterialTheme.colorScheme.primary else Color(0xFF6C63FF),
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
                            if (!msg.isUser && msg.isStreaming && (msg.content == "Loading AI..." || msg.content == "Thinking...")) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Color(0xFF6C63FF)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text("Generating response...", fontSize = 13.sp, color = Color.Gray)
                                        if (messages.count { !it.isUser && !it.isStreaming && it.content.isNotBlank() } == 0) {
                                            Text("First response may take longer while the model warms up", fontSize = 10.sp, color = Color.Gray.copy(alpha = 0.5f))
                                        }
                                    }
                                }
                            } else {
                                val annotated = parseMarkdown(msg.content + if (msg.isStreaming) " ●" else "")
                                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                                androidx.compose.foundation.text.ClickableText(
                                    text = annotated,
                                    style = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 24.sp, color = MaterialTheme.colorScheme.onSurface),
                                    onClick = { offset ->
                                        annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.let {
                                            try { uriHandler.openUri(it.item) } catch (_: Exception) {}
                                        }
                                    }
                                )
                            }
                            if (msg.mediaIds.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                                    msg.mediaIds.forEach { mediaId ->
                                        val ref = remember(mediaId) { NovampMediaVault.get(chatContext, mediaId) }
                                        if (ref != null) {
                                            Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF6C63FF).copy(alpha = 0.08f), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF6C63FF).copy(alpha = 0.2f))) {
                                                Text("${attachmentEmoji(ref)} ${ref.displayName}", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            if (!msg.isUser && !msg.isStreaming && msg.content.isNotBlank()) {
                                // Action buttons (deep links)
                                val prevUser = messages.lastOrNull { m -> m.isUser && messages.indexOf(m) < messages.indexOf(msg) }?.content.orEmpty()
                                val combined = prevUser + " " + msg.content
                                val detectedActions = remember(combined) { ActionDetector.detect(combined) }
                                ActionButtons(detectedActions)
                                var copied by remember { mutableStateOf(false) }
                                TextButton(onClick = {
                                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(msg.content))
                                    copied = true
                                }, modifier = Modifier.padding(top = 2.dp)) {
                                    Text(if (copied) "✓ Copied" else "📋 Copy", fontSize = 12.sp, color = Color.Gray)
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = Color.LightGray.copy(alpha = 0.3f), modifier = Modifier.padding(horizontal = 20.dp))
                    }
                }

                Text("Responses are AI-generated and may not always be accurate.", fontSize = 11.sp, color = Color.Gray.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)

                // Staged attachment chips (before send): tap × to remove. Files already
                // live in the vault; sending attaches their media ids to the message.
                if (pendingAttachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pendingAttachments.forEach { att ->
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFF6C63FF).copy(alpha = 0.08f), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF6C63FF).copy(alpha = 0.2f))) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)) {
                                    Text(attachmentEmoji(att.ref), fontSize = 14.sp)
                                    Spacer(Modifier.width(6.dp))
                                    Column {
                                        Text(att.ref.displayName, fontSize = 12.sp, maxLines = 1)
                                        Text(
                                            if (att.ref.renamedFromHeading && att.ref.originalName != att.ref.displayName)
                                                "Renamed from ${att.ref.originalName} · ${att.status}"
                                            else att.status,
                                            fontSize = 10.sp, color = Color.Gray, maxLines = 1
                                        )
                                    }
                                    IconButton(onClick = { pendingAttachments = pendingAttachments.filter { it.ref.id != att.ref.id } }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Close, "Remove attachment", modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = Color.LightGray.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).navigationBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText, onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message", color = Color.Gray) },
                        shape = RoundedCornerShape(24.dp), maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.LightGray, focusedBorderColor = MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(4.dp))
                    // Permanent '+' upload button, directly beside Send and always
                    // visible (local chat and Connect mode, every model tier).
                    FilledTonalIconButton(
                        onClick = { filePicker.launch(arrayOf("image/*", "application/pdf", "text/*", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "*/*")) },
                        shape = CircleShape, modifier = Modifier.size(44.dp)
                    ) { Icon(Icons.Default.Add, "Attach file", modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(4.dp))
                    FilledIconButton(
                        onClick = {
                            if (isGenerating) {
                                currentEngine?.stop()
                                isGenerating = false
                            } else if (inputText.isNotBlank() || pendingAttachments.isNotEmpty()) {
                                val typedMsg = inputText.trim(); inputText = ""
                                val userMsg = typedMsg.ifBlank { "Please read the attached file(s)." }
                                val sentAttachments = pendingAttachments
                                pendingAttachments = emptyList()
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                messages = messages + Message(userMsg, isUser = true, mediaIds = sentAttachments.map { it.ref.id })
                                isGenerating = true
                                scope.launch {
                                    // This turn's context re-reads the vault files by media
                                    // id (fresh picks use their pick-time extraction; older
                                    // conversation media re-read cached/extracted vault text),
                                    // so follow-up turns keep working after picker URIs die.
                                    val allRefs = (conversationAttachments + sentAttachments.map { it.ref }).distinctBy { it.id }
                                    conversationAttachments = allRefs
                                    val contextEntries = vaultContextEntries(chatContext, allRefs, sentAttachments, docCharBudget + 1)
                                    val attachmentContext = buildAttachmentContext(contextEntries, docCharBudget)
                                    val hasDocContext = attachmentContext.isNotBlank()
                                    if (AgentRouter.route(userMsg) == NovampAgent.LIBRARY) {
                                        val target = sentAttachments.firstOrNull()?.ref ?: allRefs.firstOrNull()
                                        if (target == null) {
                                            messages = messages + Message("[Library AI] Attach a file in this chat, then ask me to save it to your library.", isUser = false)
                                        } else {
                                            messages = messages + Message("[Library AI] Saving ${target.displayName} to your private library...", isUser = false, isStreaming = true)
                                            val saved = withContext(Dispatchers.IO) {
                                                LocalLibrary.saveFromUri(chatContext, Uri.fromFile(NovampMediaVault.fileFor(chatContext, target)), target.displayName)
                                            }
                                            messages = messages.dropLast(1) + Message(
                                                saved.fold(
                                                    onSuccess = { "[Library AI] Saved $it to your private on-device library." },
                                                    onFailure = { "[Library AI] Could not save the file: ${it.message ?: "unknown error"}" }
                                                ),
                                                isUser = false
                                            )
                                            if (saved.isSuccess) {
                                                conversationAttachments = conversationAttachments.filter { it.id != target.id }
                                            }
                                        }
                                        isGenerating = false
                                    } else if (remoteHostUrl.isNotBlank() && remoteHostPin.isNotBlank()) {
                                        listState.animateScrollToItem(maxOf(0, messages.size - 1))
                                        messages = messages + Message("Sending to Redmi AI host…", isUser = false, isStreaming = true)
                                        try {
                                            // The host caps the user message at 6,000 chars:
                                            // fit attachment context inside that budget and
                                            // say so instead of failing with HTTP 413.
                                            val remotePrompt = if (hasDocContext) {
                                                val overhead = "Context from attached file(s):\n\n\nUser question: ".length + userMsg.length
                                                val budget = (5500 - overhead).coerceAtLeast(0)
                                                val fitted = if (attachmentContext.length > budget)
                                                    attachmentContext.take(budget) + "\n[Notice: attachment text was truncated to fit the host's 6,000-character limit.]"
                                                else attachmentContext
                                                "Context from attached file(s):\n$fitted\n\nUser question: $userMsg"
                                            } else userMsg
                                            // The agent requested here is sent to the host, which runs its instruction and reports it back.
                                            val requestedAgent = AgentRouter.route(userMsg, hasDocumentContext = hasDocContext)
                                            val remote = withContext(Dispatchers.IO) { NovampHttpClient.complete(NovampHostUrl.normalize(remoteHostUrl), NovampHostPin.requireValidPin(remoteHostPin), remotePrompt, requestedAgent) }
                                            val label = remote.executedAgentName?.let { "[$it · Redmi host]" } ?: "[Redmi host]"
                                            messages = messages.dropLast(1) + Message("$label\n${remote.content}", isUser = false)
                                            val title = messages.firstOrNull { it.isUser }?.content?.take(40) ?: "New chat"
                                            convoDB.save(Conversation(currentConvoId, title, messages.filter { !it.isStreaming }, modelTier, System.currentTimeMillis()))
                                            savedConvos = convoDB.loadAll()
                                        } catch (error: Exception) { messages = messages.dropLast(1) + Message("Could not reach the Redmi AI host: ${error.message ?: "connection failed"}", isUser = false) }
                                        isGenerating = false
                                    } else {
                                        listState.animateScrollToItem(maxOf(0, messages.size - 1))
                                        messages = messages + Message("Loading AI...", isUser = false, isStreaming = true)
                                        val modelPath = llmEngine.getModelPath(modelTier)
                                        if (modelPath != null) {
                                            val engine = currentEngine ?: InferenceEngineV2(chatContext, deviceRam)
                                            currentEngine = engine
                                            val routedAgent = AgentRouter.route(userMsg, hasDocumentContext = hasDocContext)
                                            var fullText = "[${routedAgent.displayName}]\n"
                                            engine.loadModel(modelPath,
                                                onLoaded = {
                                                    scope.launch(Dispatchers.Main) { messages = messages.dropLast(1) + Message("Thinking...", isUser = false, isStreaming = true) }
                                                    val history = messages.filter { !it.isStreaming && it.content != "Loading AI..." && it.content != "Thinking..." }.dropLast(1).map { m ->
                                                        if (m.isUser) "user" to m.content else "assistant" to m.content
                                                    }
                                                    val promptWithContext = if (hasDocContext) {
                                                        "Context from attached file(s):\n$attachmentContext\n\n---\nUser question: $userMsg"
                                                    } else { userMsg }
                                                    engine.generate(promptWithContext, history = history, tier = modelTier, installedApps = installedApps, agent = routedAgent,
                                                        onToken = { token -> fullText += token; scope.launch(Dispatchers.Main) { messages = messages.dropLast(1) + Message(fullText, isUser = false, isStreaming = true); listState.animateScrollToItem(maxOf(0, messages.size - 1)) } },
                                                        onDone = {
                                                            scope.launch(Dispatchers.Main) {
                                                                messages = messages.dropLast(1) + Message(fullText, isUser = false)
                                                                isGenerating = false
                                                                // Auto-save conversation (media ids persist with each user message)
                                                                val title = messages.firstOrNull { it.isUser }?.content?.take(40) ?: "New chat"
                                                                convoDB.save(Conversation(currentConvoId, title, messages.filter { !it.isStreaming }, modelTier, System.currentTimeMillis()))
                                                                savedConvos = convoDB.loadAll()
                                                            }
                                                        },
                                                        onError = { err -> scope.launch(Dispatchers.Main) { messages = messages.dropLast(1) + Message("Error: $err", isUser = false); isGenerating = false } }
                                                    )
                                                },
                                                onError = { err -> scope.launch(Dispatchers.Main) { messages = messages.dropLast(1) + Message("⚠️ $err\n\nTry:\n- Close other apps and try again\n- Switch to a smaller model (Smart or Swift)\n- Restart your phone if the issue persists", isUser = false); isGenerating = false } }
                                            )
                                        } else {
                                            messages = messages.dropLast(1) + Message("Model not found. Re-download needed.", isUser = false)
                                            isGenerating = false
                                        }
                                    }
                                }
                            }
                        },
                        enabled = isGenerating || inputText.isNotBlank() || pendingAttachments.isNotEmpty(),
                        shape = CircleShape, modifier = Modifier.size(44.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (isGenerating) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    ) { Icon(if (isGenerating) Icons.Default.Close else Icons.Default.Send, if (isGenerating) "Stop" else "Send", modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}
