package app.hushai.android

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * Private, app-internal file library. Files are copied only after an explicit
 * user save request; choosing an attachment alone never saves it.
 */
object LocalLibrary {
    private const val MAX_FILE_BYTES = 25L * 1024L * 1024L

    fun saveFromUri(context: Context, uri: Uri, displayName: String): Result<String> = runCatching {
        val directory = File(context.filesDir, "library").apply { mkdirs() }
        val cleanName = displayName
            .substringAfterLast("/")
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim()
            .take(100)
            .ifBlank { "attachment" }
        var target = File(directory, cleanName)
        var index = 1
        while (target.exists()) {
            val stem = target.nameWithoutExtension
            val extension = target.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
            target = File(directory, "$stem ($index)$extension")
            index++
        }

        val input = context.contentResolver.openInputStream(uri)
            ?: error("The selected file could not be opened.")
        input.use { source ->
            FileOutputStream(target).use { destination ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_FILE_BYTES) { "Files larger than 25 MB are not supported yet." }
                    destination.write(buffer, 0, count)
                }
                destination.fd.sync()
            }
        }
        target.name
    }

    fun list(context: Context): List<String> =
        File(context.filesDir, "library").listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name.lowercase() }
            ?.map { it.name }
            ?: emptyList()
}
