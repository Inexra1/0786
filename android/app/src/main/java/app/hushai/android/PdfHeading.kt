package app.hushai.android

/**
 * Picks a document's first real heading from first-page text and turns it into a safe
 * file name. Pure string logic (no Android classes) so it is unit-testable on the JVM
 * and reusable for both text-extracted and OCR'd page-1 text.
 *
 * "First real heading" here is a heuristic over plain text (font sizes are not available
 * from our extractors): scan the opening lines and take the first line that looks like a
 * title/heading rather than boilerplate or body text. Page numbers, running-footer
 * fragments, URLs, and sentence-like lines (long lines ending in terminal punctuation)
 * are skipped. If nothing qualifies, null is returned and the caller keeps the
 * original file name — a guessed rename is worse than none.
 */
object PdfHeading {

    /** Lines longer than this are body text, not headings. */
    private const val MAX_HEADING_CHARS = 120
    /** Word ceiling for a heading line; longer lines are sentences. */
    private const val MAX_HEADING_WORDS = 15
    /** How many opening lines to consider before giving up. */
    private const val MAX_SCAN_LINES = 40
    /** Storage file-name length ceiling (characters, before the extension). */
    private const val MAX_FILENAME_CHARS = 80

    private val pageNumberLine = Regex(
        """(?i)^(page\s*)?[-–—\s]*\d{1,4}([-–—\s]*|(\s+of\s+\d{1,4})?)$""")
    private val romanNumeralLine = Regex("""(?i)^(x{0,3}(ix|iv|v?i{0,3}))$""")
    private val boilerplate = listOf(
        "all rights reserved", "copyright", "©", "isbn", "www.", "http://", "https://",
        "@", "printed in", "publisher", "edition", "published by", "reserved"
    )

    /**
     * First heading-like line in [pageText], cleaned up, or null when none qualifies.
     * Blank/whitespace-only input returns null.
     */
    fun firstHeading(pageText: String?): String? {
        if (pageText.isNullOrBlank()) return null
        var scanned = 0
        for (rawLine in pageText.lineSequence()) {
            val line = rawLine.trim().replace(Regex("""\s+"""), " ")
            if (line.isEmpty()) continue
            scanned++
            if (scanned > MAX_SCAN_LINES) break
            if (isHeadingCandidate(line)) return line.trimEnd('.', ':', '-')
        }
        return null
    }

    private fun isHeadingCandidate(line: String): Boolean {
        if (line.length < 3 || line.length > MAX_HEADING_CHARS) return false
        if (pageNumberLine.matches(line) || romanNumeralLine.matches(line)) return false

        val words = line.split(' ').filter { it.isNotEmpty() }
        if (words.size > MAX_HEADING_WORDS) return false
        // Body sentences end with terminal punctuation; headings usually do not.
        if (line.endsWith('.') || line.endsWith(',') || line.endsWith(';')) return false

        val lower = line.lowercase()
        if (boilerplate.any { lower.contains(it) }) return false

        // Require at least a few letters (rejects ornament lines like "--- *** ---"
        // and digit strings like "2024 report prices 12 40" fragments).
        val letters = line.count { it.isLetter() }
        if (letters < 3) return false
        if (letters.toDouble() / line.length < 0.5) return false

        // A line that is almost all digits is a stray table/header row, not a title.
        val digits = line.count { it.isDigit() }
        if (digits * 3 > line.length) return false

        return true
    }

    /**
     * Sanitizes a heading (or falls back to [fallbackName]) into a filesystem-safe
     * stored file name with [extension] (with or without a leading dot).
     * Guaranteed non-blank and free of path separators/control characters.
     */
    fun sanitizeFileName(title: String?, fallbackName: String?, extension: String = "pdf"): String {
        val ext = extension.trim().trimStart('.').lowercase().ifBlank { "pdf" }
        val base = sanitizeBase(title) ?: sanitizeBase(stripExtension(fallbackName)) ?: "document"
        return if (base.endsWith(".$ext", ignoreCase = true)) base else "$base.$ext"
    }

    /** Display title (without worrying about the extension) for attachment chips. */
    fun displayTitle(pageText: String?, fallbackName: String?): String {
        val heading = firstHeading(pageText)
        if (!heading.isNullOrBlank()) return heading.take(MAX_FILENAME_CHARS)
        val cleanFallback = stripExtension(fallbackName)
        return cleanFallback.ifBlank { "document" }
    }

    private fun sanitizeBase(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        // NOTE: no path-segment stripping here — a heading may legitimately contain
        // '/' or ':' (e.g. "A/B: Test"), which the replace below turns into '_'.
        // (Fallback *file names* are path-stripped by stripExtension before this.)
        val withoutExtension = raw.replace(Regex("""\.[A-Za-z0-9]{1,6}$"""), "")
        val replaced = withoutExtension
            .replace(Regex("""[^A-Za-z0-9 _-]+"""), "_")
            .replace(Regex("""[_\s]+"""), "_")
            .trim('_', '-', ' ', '.')
        val windowsReserved = setOf("con", "prn", "aux", "nul")
        val truncated = replaced.take(MAX_FILENAME_CHARS).trim('_', '-', ' ', '.')
        if (truncated.isBlank()) return null
        if (truncated.lowercase() in windowsReserved) return null
        return truncated
    }

    private fun stripExtension(name: String?): String {
        if (name.isNullOrBlank()) return ""
        val clean = name.substringAfterLast('/').substringAfterLast(':').trim()
        val dot = clean.lastIndexOf('.')
        return if (dot > 0) clean.substring(0, dot) else clean
    }
}
