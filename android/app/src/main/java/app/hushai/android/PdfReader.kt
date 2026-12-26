package app.hushai.android

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun <T> Task<T>.awaitNovamp(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value ->
        if (continuation.isActive) continuation.resume(value)
    }
    addOnFailureListener { error ->
        if (continuation.isActive) continuation.resumeWithException(error)
    }
    addOnCanceledListener {
        continuation.cancel()
    }
}

object PdfReader {

    fun extractFromUri(context: Context, uri: Uri): String {
        val mimeType = context.contentResolver.getType(uri) ?: ""
        val name = uri.lastPathSegment ?: ""
        Log.d("PdfReader", "File: $name, MIME: $mimeType")
        return when {
            mimeType.contains("wordprocessingml") || mimeType.contains("msword") || name.endsWith(".docx", true) || name.endsWith(".doc", true) ->
                extractDocx(context, uri)
            mimeType.startsWith("text/") || name.endsWith(".txt", true) || name.endsWith(".csv", true) || name.endsWith(".md", true) ->
                extractPlainText(context, uri)
            else -> extractText(context, uri) // PDF fallback
        }
    }

    /**
     * File-based twin of [extractFromUri] for app-owned vault files
     * (see NovampMediaVault). Same dispatch, but reads the file directly
     * instead of going through a (possibly revoked) picker URI.
     */
    fun extractFromFile(context: Context, file: File, mimeType: String = ""): String {
        val name = file.name
        Log.d("PdfReader", "File: $name, MIME: $mimeType")
        return when {
            mimeType.contains("wordprocessingml") || mimeType.contains("msword") || name.endsWith(".docx", true) || name.endsWith(".doc", true) ->
                extractDocxFromStream(FileInputStream(file))
            mimeType.startsWith("text/") || name.endsWith(".txt", true) || name.endsWith(".csv", true) || name.endsWith(".md", true) || name.endsWith(".html", true) ->
                extractPlainTextFromStream(FileInputStream(file))
            else -> extractTextFromBytes(file.readBytes()) // PDF fallback
        }
    }

    private fun extractDocx(context: Context, uri: Uri): String {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return "Could not open file"
        return extractDocxFromStream(inputStream)
    }

    private fun extractDocxFromStream(inputStream: InputStream): String {
        return try {
            val zipStream = java.util.zip.ZipInputStream(inputStream)
            val result = StringBuilder()
            var entry = zipStream.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = zipStream.bufferedReader().readText()
                    // Extract text between <w:t> tags
                    val pattern = Regex("<w:t[^>]*>([^<]*)</w:t>")
                    pattern.findAll(xml).forEach { match ->
                        result.append(match.groupValues[1])
                        result.append(" ")
                    }
                    break
                }
                entry = zipStream.nextEntry
            }
            zipStream.close()
            val text = result.toString().trim()
            if (text.isEmpty()) "Could not extract text from this Word document." else text
        } catch (e: Exception) {
            Log.e("PdfReader", "Error reading docx", e)
            "Error reading Word document: ${e.message}"
        }
    }

    private fun extractPlainText(context: Context, uri: Uri): String {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return "Could not open file"
        return extractPlainTextFromStream(inputStream)
    }

    private fun extractPlainTextFromStream(inputStream: InputStream): String {
        return try {
            inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            "Error reading file: ${e.message}"
        }
    }


    /**
     * Extract text from a PDF using Android's built-in PdfRenderer.
     * Note: PdfRenderer renders pages as images, not text.
     * For actual text extraction, we use the content as-is since most
     * modern PDFs have selectable text embedded.
     *
     * For a production app, we'd use a library like Apache PDFBox Android.
     * For now, we read the raw bytes and extract text between stream markers.
     */
    fun extractText(context: Context, uri: Uri): String {
        return try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?.let { extractTextFromBytes(it) }
                ?: "Could not read file"
        } catch (e: Exception) {
            Log.e("PdfReader", "Error reading PDF", e)
            "Error reading PDF: ${e.message}"
        }
    }

    /**
     * The raw byte-stream text heuristic behind [extractText], kept separate so
     * vault files can reuse it. Returns "[OCR_NEEDED]" when the result looks like
     * garbage/binary rather than selectable text.
     */
    fun extractTextFromBytes(bytes: ByteArray): String {
        // PDFs store text in various ways — this catches the most common
        val text = String(bytes, Charsets.ISO_8859_1)
        val extracted = StringBuilder()

        // Extract text between BT (begin text) and ET (end text) markers
        val btPattern = Regex("""\(([^)]*)\)""")
        val matches = btPattern.findAll(text)
        for (match in matches) {
            val chunk = match.groupValues[1]
            // Filter out binary garbage — only keep printable text
            val clean = chunk.filter { it.isLetterOrDigit() || it.isWhitespace() || it in ".,;:!?'-\"@#\$%&*()[]{}/<>+=_" }
            if (clean.length > 2) {
                extracted.append(clean).append(" ")
            }
        }

        val result = extracted.toString().trim()
        // Check for garbage — count printable vs non-printable
        val printableRatio = if (result.isNotEmpty()) result.count { it.isLetterOrDigit() || it.isWhitespace() || it in ".,;:!?'-\"@#\$%&*()" }.toFloat() / result.length else 0f
        val avgWordLen = if (result.contains(" ")) result.split(" ").filter { it.isNotEmpty() }.map { it.length }.average() else 0.0
        return if (result.length < 50 || printableRatio < 0.85f || avgWordLen > 15 || avgWordLen < 2.0) {
            "[OCR_NEEDED]"  // Signal to try OCR
        } else {
            // Clean up: remove duplicate spaces, PDF artifacts, short garbage fragments
            result.replace(Regex("""\s{2,}"""), " ")
                .replace(Regex("""[\x00-\x1F]"""), "")
                .trim()
        }
    }

    suspend fun extractWithOCR(context: Context, uri: Uri, maxPages: Int = 10, maxChars: Int = 10000): String {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return "Could not open PDF"
        return extractWithOCRFromPfd(pfd, maxPages, maxChars)
    }

    /** File-based twin of [extractWithOCR] for app-owned vault files. */
    suspend fun extractWithOCRFromFile(file: File, maxPages: Int = 10, maxChars: Int = 10000): String {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return extractWithOCRFromPfd(pfd, maxPages, maxChars)
    }

    private suspend fun extractWithOCRFromPfd(pfd: ParcelFileDescriptor, maxPages: Int, maxChars: Int): String {
        return try {
            val renderer = PdfRenderer(pfd)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val result = StringBuilder()
            val pages = minOf(renderer.pageCount, maxPages)

            for (i in 0 until pages) {
                val page = renderer.openPage(i)
                val scale = 150f / 72f // 150 DPI — sufficient for ML Kit, ~2x faster than 300 DPI
                val bitmap = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()

                val image = InputImage.fromBitmap(bitmap, 0)
                try {
                    val text = recognizer.process(image).awaitNovamp()
                    result.append(text.text).append("\n")
                } catch (e: Exception) {
                    Log.e("PdfReader", "OCR failed on page $i", e)
                }
                bitmap.recycle()
                if (result.length >= maxChars) {
                    Log.d("PdfReader", "Hit char budget at page ${i + 1}/$pages")
                    break
                }
            }

            renderer.close()
            pfd.close()
            recognizer.close()

            val text = result.toString().trim()
            if (text.isEmpty()) "⚠️ Could not extract text from this PDF. It may be encrypted or contain only images without readable text." else text
        } catch (e: Exception) {
            Log.e("PdfReader", "OCR extraction failed", e)
            try { pfd.close() } catch (_: Exception) {}
            "Error reading PDF with OCR: ${e.message}"
        }
    }

    /**
     * Best-effort first-page text for heading-based PDF renaming: selectable-text
     * extraction first (bounded to its opening characters — raw stream order is a
     * page-order proxy for typical PDFs), falling back to OCR of page 1 only when
     * the PDF has no usable text layer. Returns "" when neither yields text.
     */
    suspend fun firstPageText(context: Context, file: File): String {
        val fromText = try {
            extractTextFromBytes(file.readBytes())
        } catch (e: Exception) {
            Log.d("PdfReader", "First-page text extraction failed, trying OCR: ${e.message}")
            "[OCR_NEEDED]"
        }
        if (fromText != "[OCR_NEEDED]" && !fromText.startsWith("Error")) {
            return fromText.take(4_000)
        }
        val ocr = extractWithOCRFromFile(file, maxPages = 1, maxChars = 4_000)
        return if (ocr.startsWith("⚠️") || ocr.startsWith("Error")) "" else ocr
    }

    fun getPageCount(context: Context, uri: Uri): Int {
        return try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return 0
            val renderer = PdfRenderer(pfd)
            val count = renderer.pageCount
            renderer.close()
            pfd.close()
            count
        } catch (e: Exception) { 0 }
    }

    /** File-based twin of [getPageCount] for app-owned vault files. */
    fun getPageCountFromFile(file: File): Int {
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            }
        } catch (e: Exception) { 0 }
    }
}
