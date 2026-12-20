package ai.novamp.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Locale

data class ImportedDocument(val displayName: String, val file: File)

/** Private app-owned document storage, separate from temporary chat attachments. */
class DocumentLibraryStore(context: Context) {
    private val resolver = context.contentResolver
    private val libraryDir = File(context.filesDir, "library").apply { mkdirs() }
    private val incomingDir = File(context.filesDir, "incoming").apply { mkdirs() }

    fun stage(uri: Uri, suggestedName: String): File {
        val safeName = safeFileName(suggestedName)
        val target = uniqueFile(incomingDir, safeName)
        resolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Unable to read the selected attachment." }
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }

    fun saveToLibrary(file: File, requestedName: String? = null): ImportedDocument {
        require(file.isFile && file.canonicalPath.startsWith(incomingDir.canonicalPath)) {
            "Only files attached in this chat can be imported."
        }
        val base = requestedName?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
        val extension = file.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
        val target = uniqueFile(libraryDir, safeFileName(base) + extension)
        file.copyTo(target, overwrite = false)
        return ImportedDocument(target.name, target)
    }

    fun list(): List<String> = libraryDir.listFiles()
        ?.filter { it.isFile }?.map { it.name }?.sortedBy { it.lowercase(Locale.ROOT) }
        ?: emptyList()

    private fun uniqueFile(directory: File, name: String): File {
        val candidate = File(directory, name)
        if (!candidate.exists()) return candidate
        val stem = candidate.nameWithoutExtension
        val extension = candidate.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
        var index = 2
        while (File(directory, "$stem ($index)$extension").exists()) index++
        return File(directory, "$stem ($index)$extension")
    }

    private fun safeFileName(value: String): String {
        val cleaned = value.replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim().trim('.').take(100)
        return cleaned.ifBlank { "document" }
    }
}
