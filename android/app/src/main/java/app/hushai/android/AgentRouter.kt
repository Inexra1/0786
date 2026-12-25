package app.hushai.android

/**
 * Novamp's six logical local agents. They share one on-device language model;
 * routing changes the task instructions, not the inference runtime.
 */
enum class NovampAgent(
    /** Stable identifier sent over the Wi-Fi API. Never localized. */
    val wireId: String,
    val displayName: String,
    val instruction: String
) {
    MASTER(
        "master", "Master AI",
        "You are Master AI, the user's only assistant. Coordinate the task, answer directly, and do not claim to have invoked tools or agents that were not actually run."
    ),
    REASONING(
        "reasoning", "Reasoning AI",
        "You are the Reasoning AI specialist. Solve the task carefully, check assumptions, and present a concise explanation. Do not expose hidden chain-of-thought; provide a short rationale and result."
    ),
    VISION(
        "vision", "Vision AI",
        "You are the Vision AI specialist. Work only from image or document text actually supplied in the context. Extract relevant text accurately, distinguish uncertain readings, and explain the content. Never claim to see an image when only extracted text is available."
    ),
    LIBRARY(
        "library", "Library AI",
        "You are the Library AI specialist. Help organize, find, summarize, and manage content that the app has actually made available. Never claim a file was saved, moved, or found unless the app confirms that operation."
    ),
    LANGUAGE(
        "language", "Language AI",
        "You are the Language AI specialist. Help with translation, grammar, rewriting, vocabulary, and language learning. Preserve the intended meaning and respond in the requested language."
    ),
    VOICE(
        "voice", "Voice AI",
        "You are the Voice AI specialist. Handle speech-related requests and spoken-language content when speech input is actually provided. Do not claim to have recorded or played audio unless the app confirms it."
    );

    companion object {
        /** Unknown or missing ids fall back to Master, which is what the host actually runs in that case. */
        fun fromWireId(id: String?): NovampAgent = values().firstOrNull { it.wireId == id } ?: MASTER
    }
}

object AgentRouter {
    fun route(message: String, hasDocumentContext: Boolean = false): NovampAgent {
        val text = message.lowercase()

        if (hasDocumentContext || containsAny(text, "image", "photo", "picture", "screenshot", "scan this", "read this page", "ocr")) {
            return NovampAgent.VISION
        }
        if (containsAny(text, "save this", "save to library", "find in library", "my files", "organize files", "document library")) {
            return NovampAgent.LIBRARY
        }
        if (containsAny(text, "translate", "translation", "grammar", "rewrite", "rephrase", "meaning of", "in hindi", "in english", "vocabulary")) {
            return NovampAgent.LANGUAGE
        }
        if (containsAny(text, "voice", "speak", "spoken", "pronunciation", "transcribe", "audio", "listen")) {
            return NovampAgent.VOICE
        }
        if (containsAny(text, "why", "prove", "calculate", "solve", "compare", "analyze", "analyse", "reason", "step by step", "debug", "error")) {
            return NovampAgent.REASONING
        }
        return NovampAgent.MASTER
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any { text.contains(it) }
}
