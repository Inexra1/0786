package ai.novamp.app

/**
 * Conservative first-stage intent detection. The future Core model will replace
 * this phrase matcher; ambiguous requests must never trigger permanent storage.
 */
data class DocumentCommand(
    val shouldSave: Boolean,
    val requestedName: String? = null
)

object DocumentIntentParser {
    private val savePhrases = listOf(
        "save this", "save these", "save it", "save them",
        "keep this", "keep these", "keep it", "keep them",
        "add this to my library", "add these to my library",
        "put this in my library", "store this", "store these",
        "keep this for later", "download it into the phone",
        "save it on the phone", "save it to my phone",
        "put it in phone storage", "add it to my documents"
    )

    fun parse(text: String): DocumentCommand {
        val normalized = text.lowercase().replace(Regex("\\s+"), " ").trim()
        val shouldSave = savePhrases.any { normalized.contains(it) }
        val name = Regex("""(?:name it|call it|rename it to)\s+["']?([^"'.\n,]+)""",
            RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() }
        return DocumentCommand(shouldSave, name)
    }
}
