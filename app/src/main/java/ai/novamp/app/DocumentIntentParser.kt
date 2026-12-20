package ai.novamp.app

/**
 * Conservative first-stage intent detection. The future Core model will replace
 * this phrase matcher and understand context across turns. Ambiguous requests
 * must never trigger permanent storage.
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
        "add it to my library", "put this in my library",
        "put it in my library", "store this", "store these",
        "keep this for later", "keep these for later",
        "download it into the phone", "download it into my phone",
        "save it on the phone", "save it to my phone",
        "save it into the phone", "save it in the phone",
        "upload it into the phone", "upload them into the phone",
        "put it in phone storage", "add it to my documents",
        "save in my library", "store in my library"
    )

    fun parse(text: String): DocumentCommand {
        val normalized = text.lowercase().replace(Regex("\\s+"), " ").trim()
        val negated = Regex("""\b(?:don't|dont|do not|not)\s+(?:want to\s+)?(?:save|keep|store|add)\b""")
            .containsMatchIn(normalized)
        val shouldSave = !negated && savePhrases.any { normalized.contains(it) }
        val name = Regex("""(?:name it|call it|rename it to)\s+["']?([^"'.\n,]+)""",
            RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() }
        return DocumentCommand(shouldSave, name)
    }
}
