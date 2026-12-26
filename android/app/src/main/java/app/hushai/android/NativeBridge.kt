/**
 * NativeBridge.kt — JNI interface to hush_llama_bridge.cpp
 */

package app.hushai.android

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * JNI bridge to llama.cpp for on-device inference.
 *
 * The native library holds several numbered slots (one llama model/context/sampler per
 * handle; 0 means "no slot"), but app code must not create its own instance or manage
 * handles itself. Use [ModelRuntime], which owns the single NativeBridge, tracks slots,
 * applies the residency policy, and serializes loads, activations, and generations.
 *
 * Usage:
 *   val handle = bridge.loadModel("/path/to/qwen3-1.7b-q4_k_m.gguf", 2048, 4) // 0 on failure
 *   bridge.activateModel(handle)
 *   bridge.generate(formattedPrompt, 500) // runs on the active slot
 *   bridge.releaseModel(handle)
 */
class NativeBridge {

    companion object {
        private const val TAG = "NativeBridge"

        init {
            try {
                // Load both the llama shared lib and our bridge
                // Order matters: llama must be loaded first
                System.loadLibrary("llama")
                System.loadLibrary("hush_llama_bridge")
                Log.i(TAG, "Native libraries loaded successfully")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load native libraries: ${e.message}")
            }
        }
    }

    // --- JNI declarations (must match hush_llama_bridge.cpp exactly) ---

    /**
     * Load a GGUF model from disk into a new native slot and make it active.
     * Does NOT unload other slots; eviction is [ModelRuntime]'s policy decision.
     *
     * @param modelPath Absolute path to the .gguf file on device storage
     * @param nCtx      Context window size in tokens (2048 recommended for phone)
     * @param nThreads  Number of CPU threads (4-6 recommended)
     * @return the new slot handle, or 0 if the model could not be loaded
     */
    external fun loadModel(modelPath: String, nCtx: Int, nThreads: Int): Int

    /** Makes the slot [handle] the active one generations run on. False when no such slot. */
    external fun activateModel(handle: Int): Boolean

    /** The active slot handle, or 0 when no slot is active. */
    external fun getActiveHandle(): Int

    /**
     * Generate text from a formatted prompt.
     *
     * The prompt should already include the chat template formatting
     * (e.g., <|im_start|>system\n...<|im_end|>\n<|im_start|>user\n...).
     *
     * This method is BLOCKING — call from a coroutine on Dispatchers.IO.
     *
     * During generation, [onToken] is called for each generated token piece.
     * This happens on the native thread, so use Dispatchers.Main to update UI.
     *
     * @param prompt    Fully formatted prompt string with chat template tokens
     * @param maxTokens Maximum tokens to generate (500 is a good default)
     * @return The complete generated text
     */
    external fun generate(prompt: String, maxTokens: Int): String

    /** Request generation to stop. Safe to call from any thread. */
    external fun stopGeneration()

    /** Release the single slot [handle] (no-op/false if unknown). Other slots are kept. */
    external fun releaseModel(handle: Int): Boolean

    /** Release every slot and free the native backend. Only ModelRuntime calls this. */
    external fun release()

    /** Check if the ACTIVE slot is currently loaded and ready. */
    external fun isModelLoaded(): Boolean

    /** Check if slot [handle] is currently loaded and ready. */
    external fun isSlotLoaded(handle: Int): Boolean

    /** Get model description string for the active slot (for debug/UI). */
    external fun getModelInfo(): String

    // --- Callback from native code (called during generate()) ---

    /**
     * Called by JNI for each generated token.
     * Override or set a listener to handle streaming.
     *
     * NOTE: This runs on the native inference thread, NOT the main thread.
     */
    var tokenCallback: ((String) -> Unit)? = null

    @Suppress("unused") // Called from JNI
    fun onToken(token: String) {
        tokenCallback?.invoke(token)
    }
}


/**
 * InferenceEngineV2 — wraps NativeBridge for the chat UI layer.
 * Handles model loading, prompt formatting, streaming, and cleanup.
 */
class InferenceEngineV2(private val appContext: android.content.Context, private val deviceRam: Int = 8) {

    private val isBudget = deviceRam <= 5

    /** Path this chat last loaded. The native model itself is owned by [ModelRuntime], never by this object. */
    private var loadedPath: String? = null

    /**
     * Load the model. Calling it again with the already-resident path is a no-op.
     *
     * @param path     Absolute file path to the GGUF model
     * @param onLoaded Called on success (main thread)
     * @param onError  Called on failure with a user-facing message (main thread)
     */
    fun loadModel(path: String, onLoaded: () -> Unit, onError: (String) -> Unit) {
        if (path == loadedPath && isReady()) {
            Log.d("InferenceV2", "Model already loaded, skipping")
            onLoaded()
            return
        }
        val nThreads = maxOf(2, minOf(4, Runtime.getRuntime().availableProcessors() / 2))
        val nCtx = if (path.contains("0.6b") || isBudget) 2048 else 4096
        Log.d("InferenceV2", "Loading model: $path (threads=$nThreads)")

        CoroutineScope(Dispatchers.IO.limitedParallelism(1)).launch {
            val result = try {
                ModelRuntime.load(path, nCtx, nThreads, ModelOwner.LOCAL_CHAT, catalog = ModelCatalog.byPath(path))
            } catch (e: Exception) {
                Log.e("InferenceV2", "Load failed", e)
                Result.failure<Unit>(e)
            }
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = {
                        loadedPath = path
                        onLoaded()
                    },
                    onFailure = { error ->
                        loadedPath = null
                        onError(error.message ?: "Failed to load model. Device may not have enough free RAM.")
                    }
                )
            }
        }
    }

    /**
     * Generate a response (streaming).
     *
     * @param prompt  The user's message (will be wrapped in chat template)
     * @param history Conversation history as (role, content) pairs
     * @param tier    Model tier for response length guidance
     * @param onToken Called for each generated token piece
     * @param onDone  Called when generation completes
     * @param onError Called on error
     */
    fun generate(
        prompt: String,
        history: List<Pair<String, String>> = emptyList(),
        tier: String = "smart",
        installedApps: String = "",
        agent: NovampAgent = NovampAgent.MASTER,
        onToken: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isReady()) {
            onError("Model not loaded")
            return
        }

        // Build the formatted prompt with chat template
        val formatted = buildChatPrompt(prompt, history, tier, installedApps, agent)

        val startTime = System.currentTimeMillis()
        var insideThink = false
        var outputStarted = false

        // Streaming filter, applied to each token piece as the native layer emits it
        val tokenFilter: (String) -> Unit = fun(token: String) {
            // Track think blocks
            if (token.contains("<think>")) insideThink = true
            if (token.contains("</think>")) { insideThink = false; return }
            if (insideThink) return

            // Filter out special tokens
            val clean = token
                .replace("<|im_end|>", "")
                .replace("<|im_start|>", "")
                .replace("<|endoftext|>", "")
                .replace("<|eot_id|>", "")
                .replace("</s>", "")
                .replace("<think>", "")
                .replace("</think>", "")

            // Skip leading whitespace before first real content
            if (!outputStarted && clean.isBlank()) return
            if (clean.isNotEmpty()) {
                outputStarted = true
                onToken(clean)
            }
        }

        // Run generation on IO thread; ModelRuntime serializes it with any Wi-Fi host request
        CoroutineScope(Dispatchers.IO.limitedParallelism(1)).launch {
            try {
                ModelRuntime.generate(formatted, 500, owner = ModelOwner.LOCAL_CHAT, onToken = tokenFilter)
                withContext(Dispatchers.Main) {
                    val elapsed = (System.currentTimeMillis() - startTime) / 1000.0
                    val timeStr = if (elapsed >= 60) "${(elapsed / 60).toInt()}m ${(elapsed % 60).toInt()}s" else String.format("%.1f", elapsed) + "s"
                    onToken("\n\n⚡ ${timeStr}")
                    onDone()
                }
            } catch (e: Exception) {
                Log.e("InferenceV2", "Generation failed", e)
                withContext(Dispatchers.Main) {
                    onError(e.message ?: "Generation failed")
                }
            }
        }
    }

    /**
     * Build the ChatML-formatted prompt that Qwen3 expects.
     *
     * Format:
     *   <|im_start|>system\n{system_prompt}<|im_end|>
     *   <|im_start|>user\n{user_msg}<|im_end|>
     *   <|im_start|>assistant\n
     */
    private fun buildChatPrompt(
        userMessage: String,
        history: List<Pair<String, String>>,
        tier: String,
        installedApps: String = "",
        agent: NovampAgent = NovampAgent.MASTER
    ): String {
        val lengthGuide = when (tier) {
            "swift" -> "Be brief. 2-3 sentences max."
            "genius" -> "Give thorough answers. Use examples when helpful. Up to 2-3 short paragraphs."
            else -> "Give clear, focused answers. 1-2 short paragraphs max."
        }

        val systemPrompt = if (isBudget) {
            buildString {
                append("You are Novamp. " + agent.instruction + " ")
                append("Be honest. Never invent phone numbers or URLs. Respond in the user's language. ")
                append("/no_think\n")
                append(lengthGuide)
                
                if (installedApps.isNotEmpty()) append(" $installedApps")
            }
        } else {
            val now = java.text.SimpleDateFormat(
                "EEEE, MMMM d, yyyy", java.util.Locale.getDefault()
            ).format(java.util.Date())

            buildString {
                append("You are Novamp, a private assistant running on-device. " + agent.instruction + " ")
                append("No data leaves this phone. Today is $now. ")
                append("Respond in the user's language.\n")
                append("Be helpful and share what you know. Never invent specific phone numbers, URLs, or addresses. If asked about current hours, prices, or whether a place is still open, note that your info may be outdated. ")
                append("You work offline with no internet access.\n")
                append("/no_think\n")
                append("STYLE: $lengthGuide Match the user's tone.\n")
                append("When mentioning places, include the full name and address if known. When mentioning phone numbers, include the full number.\n")
                if (installedApps.isNotEmpty()) append("$installedApps\n")
            }
        }

        val maxTurns = if (isBudget) 5 else 6

        return buildString {
            append("<|im_start|>system\n$systemPrompt<|im_end|>\n")

            val recentHistory = history.takeLast(maxTurns)
            for ((role, content) in recentHistory) {
                append("<|im_start|>$role\n$content<|im_end|>\n")
            }

            append("<|im_start|>user\n$userMessage<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
    }

    /** Stops generation. Does not unload: the Wi-Fi host may be using the same resident model. */
    fun stop() {
        ModelRuntime.stopGeneration(ModelOwner.LOCAL_CHAT)
    }

    /** Forgets this chat's model reference. The shared native model is released only by ModelRuntime. */
    fun release() {
        stop()
        loadedPath = null
    }

    fun isReady(): Boolean = loadedPath?.let { ModelRuntime.isResident(it) } ?: false
}
