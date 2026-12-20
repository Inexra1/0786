package ai.novamp.app

/**
 * Product-level catalog for Novamp's six logical agents.
 *
 * Agents are roles, not six permanently resident models. The lightweight
 * controller/catalog remains available while model weights and specialist
 * engines are activated only for the selected task.
 */
enum class AgentId { CORE, LOGIC, VISION, SCHOLAR, LINGUA, VOICE }

enum class AgentEngine {
    LANGUAGE_MODEL,
    OCR_ENGINE,
    LOCAL_DOCUMENT_INDEX,
    SPEECH_RECOGNITION
}

data class AgentSpec(
    val id: AgentId,
    val displayName: String,
    val responsibility: String,
    val engine: AgentEngine,
    val requiresLanguageModel: Boolean
)

object AgentCatalog {
    val all: List<AgentSpec> = listOf(
        AgentSpec(AgentId.CORE, "Novamp Core",
            "Main chatbox, intent understanding, delegation and final response",
            AgentEngine.LANGUAGE_MODEL, true),
        AgentSpec(AgentId.LOGIC, "Novamp Logic",
            "Deeper reasoning and multi-step problem solving",
            AgentEngine.LANGUAGE_MODEL, true),
        AgentSpec(AgentId.VISION, "Novamp Vision",
            "Extracts text from images and scanned pages using on-device OCR",
            AgentEngine.OCR_ENGINE, false),
        AgentSpec(AgentId.SCHOLAR, "Novamp Scholar",
            "Searches locally imported documents and returns relevant passages",
            AgentEngine.LOCAL_DOCUMENT_INDEX, false),
        AgentSpec(AgentId.LINGUA, "Novamp Lingua",
            "Translation and language-focused assistance using the shared local model",
            AgentEngine.LANGUAGE_MODEL, true),
        AgentSpec(AgentId.VOICE, "Novamp Voice",
            "Offline speech recognition for voice input",
            AgentEngine.SPEECH_RECOGNITION, false)
    )

    fun get(id: AgentId): AgentSpec = all.first { it.id == id }
}
