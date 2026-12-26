package app.hushai.android

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A file smaller than this cannot be a usable GGUF model, so it is treated as missing or partial. */
private const val MIN_MODEL_BYTES = 1_000_000L
/** Downloads are written here and renamed into place only after they fully succeed. */
private const val PARTIAL_SUFFIX = ".part"
private const val MAX_REDIRECTS = 5

data class ModelInfo(
    val id: String,
    val name: String,
    val url: String,
    val fileName: String,
    val sizeMB: Int,
    /**
     * Optional expected SHA-256 (lowercase hex). A mismatch is reported as a warning and the file
     * is kept, so custom or re-quantized GGUF builds stay usable for personal testing.
     */
    val sha256: String? = null
)

/**
 * In-app downloadable models, derived from [ModelCatalog] so the download metadata and the
 * residency catalog can never drift apart. Experimental catalog entries are excluded:
 * [ModelCatalog.downloadable] only contains models the downloader may actually fetch.
 */
val MODELS = ModelCatalog.downloadable.associate { entry ->
    entry.id to ModelInfo(
        id = entry.id,
        // Short UI name kept stable ("Swift"/"Smart"/"Genius"); full label lives in the catalog.
        name = when (entry.id) { "swift" -> "Swift"; "smart" -> "Smart"; "genius" -> "Genius"; else -> entry.label },
        url = entry.downloadUrl,
        fileName = entry.filename,
        sizeMB = entry.sizeMB
    )
}

sealed class DownloadState {
    object Idle : DownloadState()
    data class Downloading(val progress: Float, val downloadedMB: Int, val totalMB: Int) : DownloadState()
    /** [integrityNote] is non-null only when the optional SHA-256 check did not match. The file is kept. */
    data class Complete(val integrityNote: String? = null) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

sealed class LLMState {
    object NotLoaded : LLMState()
    object Loading : LLMState()
    object Ready : LLMState()
    data class Error(val message: String) : LLMState()
}

class LLMEngine(private val context: Context) {

    @Volatile private var downloadJob: Job? = null
    @Volatile private var activeConnection: HttpURLConnection? = null
    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState: StateFlow<DownloadState> = _downloadState

    private val _llmState = MutableStateFlow<LLMState>(LLMState.NotLoaded)
    val llmState: StateFlow<LLMState> = _llmState

    private val modelsDir = File(context.filesDir, "models")

    init {
        modelsDir.mkdirs()
        // Any partial file is left over from an interrupted download and is never a usable model.
        modelsDir.listFiles()?.filter { it.name.endsWith(PARTIAL_SUFFIX) }?.forEach { it.delete() }
    }

    fun isModelDownloaded(tierId: String): Boolean {
        val model = MODELS[tierId] ?: return false
        val file = File(modelsDir, model.fileName)
        return file.isFile && file.length() > MIN_MODEL_BYTES
    }

    fun getModelPath(tierId: String): String? {
        val model = MODELS[tierId] ?: return null
        val file = File(modelsDir, model.fileName)
        return if (file.exists()) file.absolutePath else null
    }

    /**
     * Downloads the tier's GGUF into a temp file, then renames it into place on success.
     * Cancellation or failure deletes the temp file, so a partial download is never mistaken for a model.
     */
    suspend fun downloadModel(tierId: String) {
        val model = MODELS[tierId] ?: return
        if (isModelDownloaded(tierId)) {
            _downloadState.value = DownloadState.Complete()
            return
        }
        val target = File(modelsDir, model.fileName)
        val partial = File(modelsDir, model.fileName + PARTIAL_SUFFIX)

        withContext(Dispatchers.IO) {
            downloadJob = coroutineContext[Job]
            try {
                _downloadState.value = DownloadState.Downloading(0f, 0, model.sizeMB)
                partial.delete()

                val connection = openFollowingRedirects(URL(model.url))
                activeConnection = connection
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("Model server returned HTTP $code")
                    val totalBytes = connection.contentLengthLong
                    connection.inputStream.use { input ->
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                val progress = if (totalBytes > 0) downloaded.toFloat() / totalBytes else 0f
                                _downloadState.value = DownloadState.Downloading(
                                    progress, (downloaded / 1048576).toInt(), model.sizeMB
                                )
                            }
                        }
                    }
                    if (totalBytes > 0 && downloaded != totalBytes) {
                        throw IOException("Download was incomplete ($downloaded of $totalBytes bytes)")
                    }
                } finally {
                    connection.disconnect()
                    activeConnection = null
                }

                if (partial.length() <= MIN_MODEL_BYTES) throw IOException("Downloaded file is too small to be a model")

                val actual = digest.digest().toHex()
                val expected = model.sha256?.lowercase()
                val note = if (expected != null && expected != actual) {
                    "Checksum mismatch: expected ${expected.take(12)}…, got ${actual.take(12)}…. The file was kept; test it carefully."
                } else null

                if (target.exists() && !target.delete()) throw IOException("Could not replace the existing model file")
                if (!partial.renameTo(target)) throw IOException("Could not finish saving the model file")
                _downloadState.value = DownloadState.Complete(note)
            } catch (e: CancellationException) {
                partial.delete()
                _downloadState.value = DownloadState.Idle
                throw e
            } catch (e: Exception) {
                partial.delete()
                // cancelDownload() disconnects the socket, which surfaces here as an IOException; that is a cancel, not an error.
                if (!isActive) {
                    _downloadState.value = DownloadState.Idle
                    throw CancellationException("Download cancelled")
                }
                _downloadState.value = DownloadState.Error(e.message ?: "Download failed")
            } finally {
                downloadJob = null
            }
        }
    }

    /** Stops an in-flight download, removes its temp file, and leaves any finished model untouched. */
    fun cancelDownload(tierId: String) {
        downloadJob?.cancel()
        activeConnection?.disconnect()
        MODELS[tierId]?.let { File(modelsDir, it.fileName + PARTIAL_SUFFIX).delete() }
        _downloadState.value = DownloadState.Idle
    }

    fun deleteModel(tierId: String) {
        val model = MODELS[tierId] ?: return
        File(modelsDir, model.fileName).delete()
        File(modelsDir, model.fileName + PARTIAL_SUFFIX).delete()
    }

    fun getDownloadedModelSize(): Long {
        return modelsDir.listFiles()?.sumOf { it.length() } ?: 0
    }

    private fun openFollowingRedirects(start: URL): HttpURLConnection {
        var url = start
        for (hop in 0..MAX_REDIRECTS) {
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000
                readTimeout = 30000
                instanceFollowRedirects = false
            }
            val code = connection.responseCode
            if (code !in setOf(301, 302, 303, 307, 308)) return connection
            val location = connection.getHeaderField("Location") ?: throw IOException("Download redirect had no destination")
            connection.disconnect()
            url = URL(url, location)
        }
        throw IOException("Too many download redirects")
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
