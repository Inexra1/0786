package ai.novamp.app

/** Six named specialist roles, not six permanently resident language models. */
enum class AgentId { CORE, LOGIC, VISION, SCHOLAR, LINGUA, VOICE }

enum class AgentEngine { LANGUAGE_MODEL, OCR_ENGINE, LOCAL_DOCUMENT_INDEX, SPEECH_RECOGNITION }

data class AgentSpec(
    val id: AgentId,
    val displayName: String,
    val responsibility: String,
    val engine: AgentEngine,
    val requiresLanguageModel: Boolean
)

object AgentCatalog {
    val all: List<AgentSpec> = listOf(
        AgentSpec(AgentId.CORE, "Master AI", "Main assistant: understands requests, delegates work and presents the final response", AgentEngine.LANGUAGE_MODEL, true),
        AgentSpec(AgentId.LOGIC, "Reasoning AI", "Deeper reasoning, mathematics and multi-step problem solving", AgentEngine.LANGUAGE_MODEL, true),
        AgentSpec(AgentId.VISION, "Vision AI", "Reads images and scanned pages and extracts text using on-device OCR", AgentEngine.OCR_ENGINE, false),
        AgentSpec(AgentId.SCHOLAR, "Library AI", "Searches locally saved documents and returns relevant passages", AgentEngine.LOCAL_DOCUMENT_INDEX, false),
        AgentSpec(AgentId.LINGUA, "Language AI", "Translation and language-focused assistance using the shared local model", AgentEngine.LANGUAGE_MODEL, true),
        AgentSpec(AgentId.VOICE, "Voice AI", "Offline speech recognition for voice input", AgentEngine.SPEECH_RECOGNITION, false)
    )

    fun get(id: AgentId): AgentSpec = all.first { it.id == id }
}
