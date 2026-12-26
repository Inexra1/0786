package app.hushai.android

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device OCR for image attachments. No image is uploaded to a server.
 */
object ImageTextReader {
    suspend fun extract(context: Context, uri: Uri, maxChars: Int = 5000): String {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val image = InputImage.fromFilePath(context, uri)
            val result = recognizer.process(image).awaitNovampImage()
            val text = result.text.trim()
            when {
                text.isEmpty() -> "⚠️ Vision AI could not find readable text in this image."
                else -> text.take(maxChars)
            }
        } catch (error: Exception) {
            "⚠️ Could not scan this image: ${error.message ?: "unknown error"}"
        } finally {
            recognizer.close()
        }
    }

    /**
     * File-based twin of [extract] for app-owned vault files (see NovampMediaVault):
     * reads the persisted copy by [File] instead of a picker [Uri] whose grant may
     * have been revoked by the time a later message re-reads it.
     */
    suspend fun extractFromFile(context: Context, file: File, maxChars: Int = 5000): String {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val image = InputImage.fromFilePath(context, Uri.fromFile(file))
            val result = recognizer.process(image).awaitNovampImage()
            val text = result.text.trim()
            when {
                text.isEmpty() -> "⚠️ Vision AI could not find readable text in this image."
                else -> text.take(maxChars)
            }
        } catch (error: Exception) {
            "⚠️ Could not scan this image: ${error.message ?: "unknown error"}"
        } finally {
            recognizer.close()
        }
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.awaitNovampImage(): T =
        suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { value ->
                if (continuation.isActive) continuation.resume(value)
            }
            addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
            addOnCanceledListener { continuation.cancel() }
        }
}
