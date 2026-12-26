package app.hushai.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Which feature asked for the resident model. A Wi-Fi host pins its model so local chat cannot swap it out. */
enum class ModelOwner { LOCAL_CHAT, WIFI_HOST }

/** Thrown when a generation could not start within the caller's wait budget. */
class ModelBusyException(message: String) : Exception(message)

/**
 * The single owner of the native llama.cpp instance.
 *
 * hush_llama_bridge.cpp keeps one process-wide model. Two NativeBridge objects would free each
 * other's model (loadModel and release both tear down the global state), so every load, unload,
 * and generation in the app goes through this object. [mutex] serializes them: at most one model
 * is resident and at most one generation runs at a time.
 */
object ModelRuntime {
    private val bridge = NativeBridge()
    private val mutex = Mutex()

    private val _resident = MutableStateFlow<String?>(null)

    /** Absolute path of the GGUF currently resident in native memory, or null when nothing is loaded. */
    val resident: StateFlow<String?> = _resident.asStateFlow()

    @Volatile private var hostPinned = false
    /** Identifies which UI/service may cancel the currently executing native generation. */
    @Volatile private var activeGenerationOwner: ModelOwner? = null

    /** True only when [path] is the resident model and the native side still reports it loaded. */
    fun isResident(path: String): Boolean = _resident.value == path && bridge.isModelLoaded()

    /**
     * Loads [path] unless it is already resident (then nCtx and nThreads are ignored).
     * Returns a failure instead of throwing for expected problems, so callers can show the message.
     */
    suspend fun load(path: String, nCtx: Int, nThreads: Int, owner: ModelOwner): Result<Unit> =
        mutex.withLock {
            if (isResident(path)) {
                if (owner == ModelOwner.WIFI_HOST) hostPinned = true
                return@withLock Result.success(Unit)
            }
            if (owner == ModelOwner.LOCAL_CHAT && hostPinned) {
                return@withLock Result.failure(
                    IllegalStateException("The Wi-Fi host is serving a different model. Stop hosting before switching models.")
                )
            }
            // The native loader frees whatever is resident before it tries the new file.
            hostPinned = false
            _resident.value = null
            val loaded = withContext(Dispatchers.IO) { bridge.loadModel(path, nCtx, nThreads) }
            if (!loaded) {
                return@withLock Result.failure(
                    IllegalStateException("The model could not be loaded. It may need more free RAM, or the file may be damaged.")
                )
            }
            _resident.value = path
            if (owner == ModelOwner.WIFI_HOST) hostPinned = true
            Result.success(Unit)
        }

    /** Releases the native model if the Wi-Fi host pinned it. Waits for any in-flight load or generation. */
    suspend fun releaseHostModel() {
        mutex.withLock {
            if (!hostPinned) return@withLock
            bridge.release()
            hostPinned = false
            _resident.value = null
        }
    }

    /**
     * Runs one generation and returns the raw text. [maxWaitMs] null means wait as long as needed
     * (local chat); a value makes the caller give up with [ModelBusyException] (Wi-Fi host).
     */
    suspend fun generate(
        formattedPrompt: String,
        maxTokens: Int,
        maxWaitMs: Long? = null,
        owner: ModelOwner = ModelOwner.LOCAL_CHAT,
        onToken: ((String) -> Unit)? = null
    ): String {
        val acquired = if (maxWaitMs == null) {
            mutex.lock()
            true
        } else {
            withTimeoutOrNull(maxWaitMs) { mutex.lock(); true } == true
        }
        if (!acquired) throw ModelBusyException("The AI model is busy with another request. Try again in a moment.")
        try {
            if (!bridge.isModelLoaded()) throw IllegalStateException("No model is loaded.")
            activeGenerationOwner = owner
            bridge.tokenCallback = onToken
            val raw = withContext(Dispatchers.IO) { bridge.generate(formattedPrompt, maxTokens) }
            // The native layer reports failures as "[Error: ...]" text instead of throwing.
            if (raw.startsWith("[Error:")) throw IllegalStateException(raw.removePrefix("[").removeSuffix("]"))
            return raw
        } finally {
            bridge.tokenCallback = null
            activeGenerationOwner = null
            mutex.unlock()
        }
    }

    /** Cancels only a generation owned by the caller; local UI Stop cannot cancel a Wi-Fi request. */
    fun stopGeneration(owner: ModelOwner = ModelOwner.LOCAL_CHAT) {
        if (activeGenerationOwner == owner) bridge.stopGeneration()
    }
}
