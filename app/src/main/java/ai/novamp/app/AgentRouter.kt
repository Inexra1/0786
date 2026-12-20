package ai.novamp.app

/**
 * Signals available to the first-stage local router.
 * This rule-based router is a bootstrap/fallback, not Core's final reasoning.
 */
data class TaskSignals(
    val text: String,
    val hasImage: Boolean = false,
    val hasDocument: Boolean = false,
    val isVoiceInput: Boolean = false
)

data class AgentDispatch(
    val agent: AgentId,
    val reason: String,
    val returnToCore: Boolean = true
)

object AgentRouter {
    fun route(signals: TaskSignals): AgentDispatch {
        val normalized = signals.text.lowercase()

        if (signals.isVoiceInput) {
            return AgentDispatch(AgentId.VOICE, "Voice input requires offline speech recognition.")
        }
        if (signals.hasImage || containsAny(normalized,
                "read this image", "read this photo", "extract text",
                "what is written", "explain this picture", "scan this")) {
            return AgentDispatch(AgentId.VISION, "Image or text extraction task detected.")
        }
        if (signals.hasDocument || containsAny(normalized,
                "in my document", "in my notes", "in my textbook",
                "search my pdf", "find in my files")) {
            return AgentDispatch(AgentId.SCHOLAR, "Local document retrieval task detected.")
        }
        if (containsAny(normalized,
                "translate", "translation", "meaning in hindi",
                "meaning in english", "grammar", "pronunciation")) {
            return AgentDispatch(AgentId.LINGUA, "Language-focused task detected.")
        }
        if (containsAny(normalized,
                "prove", "derive", "solve", "calculate", "equation",
                "step by step", "reason through")) {
            return AgentDispatch(AgentId.LOGIC, "Reasoning or mathematics task detected.")
        }
        return AgentDispatch(AgentId.CORE, "General conversation remains with the main agent.")
    }

    private fun containsAny(text: String, vararg phrases: String): Boolean =
        phrases.any { phrase -> text.contains(phrase) }
}
