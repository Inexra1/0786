package app.hushai.android

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * One persisted vault item. [id] is the stable reference messages store; the picker
 * [android.net.Uri] that produced it is never kept. [originalName] is the name the
 * user picked; [displayName] is the (possibly PDF-heading-renamed) name the file is
 * stored under now and the name shown on attachment chips.
 */
data class MediaRef(
    val id: String,
    val originalName: String,
    val displayName: String,
    val mimeType: String,
    val sha256: String,
    val sizeBytes: Long,
    val createdAtMs: Long,
    /** File name inside `novamp_media/<id>/` (equals [displayName] unless renamed). */
    val storedFileName: String,
    /** Bounded extracted text cached at import time, re-readable by later messages. */
    val extractedText: String? = null,
    val renamedFromHeading: Boolean = false,
    val pageCount: Int = 0
)

/**
 * Persistent, app-owned media store: `files/novamp_media/<id>/<file>` plus a
 * `metadata.json` index entry in the same directory.
 *
 * Everything picked in chat (image, PDF, document) is copied here first — while
 * streaming from the picker URI, computing SHA-256 and the true size — so later
 * turns (local, or remote after re-sending the bounded extracted text) can re-read
 * the file by media id without depending on an ephemeral picker URI or its grant.
 *
 * Import/rename/update functions do file IO and must be called off the main thread.
 */
object NovampMediaVault {

    /** Vault import cap. Local storage only; remote sends stay bounded by the text budget. */
    const val MAX_MEDIA_BYTES = 25L * 1024L * 1024L

    /** Cached extracted text is bounded so metadata stays lightweight. */
    const val MAX_CACHED_TEXT_CHARS = 12_000

    private const val DIR_NAME = "novamp_media"
    private const val META_FILE = "metadata.json"

    fun vaultRoot(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { mkdirs() }

    fun itemDir(context: Context, id: String): File = File(vaultRoot(context), id)

    /**
     * Copies [uri] into the vault under a fresh id. The stored file name is a sanitized
     * version of [originalName] (see [safeStoredName] callers pass already-clean names
     * for PDFs after heading renames use [renameStoredFile]).
     */
    fun importFromUri(
        context: Context,
        uri: Uri,
        originalName: String,
        mimeType: String
    ): MediaRef {
        val id = UUID.randomUUID().toString()
        val dir = itemDir(context, id).apply { mkdirs() }
        val storedName = safeStoredName(originalName, mimeType)
        val target = File(dir, storedName)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L

        val input = context.contentResolver.openInputStream(uri)
        if (input == null) {
            dir.deleteRecursively()
            error("The selected file could not be opened.")
        }
        try {
            input.use { source ->
                FileOutputStream(target).use { destination ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_MEDIA_BYTES) {
                            "Files larger than 25 MB are not supported yet."
                        }
                        digest.update(buffer, 0, count)
                        destination.write(buffer, 0, count)
                    }
                    destination.fd.sync()
                }
            }
        } catch (failure: Exception) {
            // Never leave a half-copied item behind: without metadata it would be
            // invisible to list() but would still waste vault storage.
            dir.deleteRecursively()
            throw failure
        }
        if (total == 0L) {
            dir.deleteRecursively()
            error("The selected file was empty.")
        }

        val ref = MediaRef(
            id = id,
            originalName = originalName.substringAfterLast('/').substringAfterLast(':'),
            displayName = storedName,
            mimeType = mimeType.ifBlank { guessMimeType(originalName) },
            sha256 = digest.digest().toHex(),
            sizeBytes = total,
            createdAtMs = System.currentTimeMillis(),
            storedFileName = storedName
        )
        writeMeta(dir, ref)
        return ref
    }

    /** Loads one item's metadata by id, or null when unknown/corrupt/absent. */
    fun get(context: Context, id: String): MediaRef? {
        val meta = File(itemDir(context, id), META_FILE)
        if (!meta.isFile) return null
        return try {
            refFromJson(JSONObject(meta.readText()))
        } catch (_: Exception) {
            null
        }
    }

    /** All vault items, newest first. Corrupt entries are skipped, never fatal. */
    fun list(context: Context): List<MediaRef> =
        vaultRoot(context).listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir -> get(context, dir.name) }
            ?.sortedByDescending { it.createdAtMs }
            ?: emptyList()

    fun fileFor(context: Context, ref: MediaRef): File =
        File(itemDir(context, ref.id), ref.storedFileName)

    fun fileForId(context: Context, id: String): File? =
        get(context, id)?.let { fileFor(context, it) }?.takeIf { it.isFile }

    /** Cached extracted text for [ref], if extraction already ran and was persisted. */
    fun cachedText(context: Context, ref: MediaRef): String? =
        ref.extractedText?.takeIf { it.isNotBlank() } ?: get(context, ref.id)?.extractedText

    /** Persists bounded extracted text (+ optional page count) on the vault item. */
    fun updateExtractedText(context: Context, ref: MediaRef, text: String?, pageCount: Int = ref.pageCount): MediaRef {
        val updated = ref.copy(
            extractedText = text?.take(MAX_CACHED_TEXT_CHARS),
            pageCount = pageCount
        )
        writeMeta(itemDir(context, ref.id), updated)
        return updated
    }

    /**
     * Renames the stored file (used for PDF heading renames) and updates the display
     * name, flagging [MediaRef.renamedFromHeading]. [MediaRef.originalName] and the id
     * never change, so existing message references keep resolving.
     */
    fun renameStoredFile(context: Context, ref: MediaRef, newDisplayName: String): MediaRef {
        val clean = safeStoredName(newDisplayName, ref.mimeType)
        val dir = itemDir(context, ref.id)
        val source = fileFor(context, ref)
        val destination = File(dir, clean)
        if (source.absolutePath != destination.absolutePath) {
            if (destination.exists()) destination.delete()
            check(source.renameTo(destination)) { "Could not rename the stored file." }
        }
        val updated = ref.copy(
            displayName = clean,
            storedFileName = clean,
            renamedFromHeading = true
        )
        writeMeta(dir, updated)
        return updated
    }

    /** Deletes the item's whole directory. Unknown ids are a no-op. */
    fun delete(context: Context, id: String) {
        itemDir(context, id).deleteRecursively()
    }

    // --- metadata (de)serialization -------------------------------------------------

    private fun writeMeta(dir: File, ref: MediaRef) {
        dir.mkdirs()
        val json = JSONObject().apply {
            put("id", ref.id)
            put("originalName", ref.originalName)
            put("displayName", ref.displayName)
            put("mimeType", ref.mimeType)
            put("sha256", ref.sha256)
            put("size", ref.sizeBytes)
            put("createdAtMs", ref.createdAtMs)
            put("storedFileName", ref.storedFileName)
            ref.extractedText?.let { put("extractedText", it) }
            put("renamedFromHeading", ref.renamedFromHeading)
            put("pageCount", ref.pageCount)
        }
        // Write via a temp sibling + rename so a crash mid-write cannot corrupt the index.
        val tmp = File(dir, "$META_FILE.tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(File(dir, META_FILE))) {
            File(dir, META_FILE).writeText(json.toString())
            tmp.delete()
        }
    }

    private fun refFromJson(json: JSONObject): MediaRef = MediaRef(
        id = json.getString("id"),
        originalName = json.optString("originalName", "document"),
        displayName = json.optString("displayName", "document"),
        mimeType = json.optString("mimeType", ""),
        sha256 = json.optString("sha256", ""),
        sizeBytes = json.optLong("size", 0L),
        createdAtMs = json.optLong("createdAtMs", 0L),
        storedFileName = json.optString("storedFileName", json.optString("displayName", "document")),
        extractedText = json.optString("extractedText", "").ifBlank { null },
        renamedFromHeading = json.optBoolean("renamedFromHeading", false),
        pageCount = json.optInt("pageCount", 0)
    )

    // --- helpers --------------------------------------------------------------------

    /**
     * Filesystem-safe stored name for [originalName]: base name only, control/path
     * characters replaced, extension preserved (or inferred from [mimeType] when the
     * picked name had none), length-capped. The "<id>/" directory is the uniqueness
     * boundary, so two identical names never collide across items.
     */
    fun safeStoredName(originalName: String, mimeType: String): String {
        var name = originalName.substringAfterLast('/').substringAfterLast(':').trim()
        if (name.isBlank()) name = "document"
        val dot = name.lastIndexOf('.')
        val hasExtension = dot > 0 && dot < name.length - 1 && name.length - dot <= 6
        val stem = (if (hasExtension) name.substring(0, dot) else name)
            .replace(Regex("""[^A-Za-z0-9._ -]+"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '_')
            .take(80)
            .ifBlank { "document" }
        val extension = if (hasExtension) {
            name.substring(dot + 1).lowercase().take(6)
        } else {
            extensionForMimeType(mimeType)
        }
        return if (extension.isBlank()) stem else "$stem.$extension"
    }

    fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "csv" -> "text/csv"
        "html", "htm" -> "text/html"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "doc" -> "application/msword"
        else -> ""
    }

    private fun extensionForMimeType(mimeType: String): String = when (mimeType.lowercase()) {
        "application/pdf" -> "pdf"
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "text/plain" -> "txt"
        "text/markdown" -> "md"
        "text/csv" -> "csv"
        "text/html" -> "html"
        else -> ""
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
