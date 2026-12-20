package com.bookshelf.reader.bookshelf.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.bookshelf.reader.auth.domain.AuthRepository
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.core.network.SupabaseHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Resolves and caches Page 1 of a book's PDF as its cover image.
 *
 * Priority order:
 * 1. Existing local disk cache (`cacheDir/covers/{bookId}.jpg`).
 * 2. Local PDF page 0 rendered offline via Android `PdfRenderer` when the PDF is downloaded.
 * 3. Private Google Drive Page 1 thumbnail streamed through `download-book?cover_book_id=...`.
 */
class PdfCoverCacheManager(
    private val context: Context,
    private val authRepository: AuthRepository,
    private val api: SupabaseHttpClient
) {
    private val coversDir: File by lazy {
        File(context.cacheDir, "covers").apply { mkdirs() }
    }

    suspend fun resolveCoverFile(book: ShelfBook): File? = withContext(Dispatchers.IO) {
        val cacheFile = File(coversDir, "${book.id}.jpg")
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            return@withContext cacheFile
        }

        val localPath = book.localFilePath
        if (!localPath.isNullOrBlank()) {
            val localPdf = File(localPath)
            if (localPdf.exists() && localPdf.length() > 0L) {
                if (renderFirstPdfPageToJpeg(localPdf, cacheFile)) {
                    return@withContext cacheFile
                }
            }
        }

        val token = authRepository.getValidAccessToken() ?: return@withContext null
        val downloaded = api.downloadBookCoverImage(
            accessToken = token,
            bookId = book.id,
            destinationFile = cacheFile
        )
        if (downloaded && cacheFile.exists() && cacheFile.length() > 0L) {
            cacheFile
        } else {
            null
        }
    }

    private fun renderFirstPdfPageToJpeg(pdfFile: File, destinationFile: File): Boolean {
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        var bitmap: Bitmap? = null

        return try {
            descriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            if (renderer.pageCount <= 0) return false

            page = renderer.openPage(0)
            val targetWidth = 420
            val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
            val targetHeight = (page.height * scale).roundToInt().coerceIn(220, 760)

            bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

            destinationFile.parentFile?.mkdirs()
            FileOutputStream(tempFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                out.flush()
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            destinationFile.exists() && destinationFile.length() > 0L
        } catch (_: Throwable) {
            tempFile.delete()
            false
        } finally {
            runCatching { page?.close() }
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
            runCatching { bitmap?.recycle() }
        }
    }
}
