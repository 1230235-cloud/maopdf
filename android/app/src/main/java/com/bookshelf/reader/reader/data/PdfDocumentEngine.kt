package com.bookshelf.reader.reader.data

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.bookshelf.reader.reader.domain.NormalizedRect
import com.bookshelf.reader.reader.domain.NormalizedWordBox
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.StringWriter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PageDimensions(
    val aspectRatioWidthOverHeight: Float
)

class PdfDocumentEngine(private val pdfFile: File) : AutoCloseable {

    private val descriptor: ParcelFileDescriptor =
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = PdfRenderer(descriptor)

    private val renderMutex = Mutex()
    private val textMutex = Mutex()

    private var pdDocument: PDDocument? = null

    private val bitmapCache = object : LruCache<String, Bitmap>(6) {}
    private val wordCache = mutableMapOf<Int, List<NormalizedWordBox>>()

    val pageCount: Int
        get() = renderer.pageCount

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap =
        withContext(Dispatchers.IO) {
            val safeIndex = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            val bucketWidth = (targetWidthPx / 64).coerceAtLeast(8) * 64
            val cacheKey = "$safeIndex@$bucketWidth"

            bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

            renderMutex.withLock {
                bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withLock it }

                renderer.openPage(safeIndex).use { page ->
                    val scale = (bucketWidth.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1f, 3f)
                    val w = (page.width * scale).toInt().coerceAtLeast(1)
                    val h = (page.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmapCache.put(cacheKey, bmp)
                    bmp
                }
            }
        }

    /**
     * Extracts normalized [0..1] word bounding boxes from a digital PDF page.
     * Returns an empty list on scanned image-only pages.
     */
    suspend fun extractWordBoxes(pageIndex: Int): List<NormalizedWordBox> =
        withContext(Dispatchers.IO) {
            val safeIndex = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            textMutex.withLock {
                wordCache[safeIndex]?.let { return@withLock it }

                val extracted = runCatching {
                    val doc = pdDocument ?: PDDocument.load(pdfFile).also { pdDocument = it }
                    if (safeIndex >= doc.numberOfPages) {
                        emptyList()
                    } else {
                        val words = mutableListOf<NormalizedWordBox>()
                        val stripper = object : PDFTextStripper() {
                            override fun writeString(
                                text: String?,
                                textPositions: MutableList<TextPosition>?
                            ) {
                                if (textPositions.isNullOrEmpty()) return
                                collectWordsFromPositions(textPositions, words)
                            }
                        }
                        stripper.sortByPosition = true
                        stripper.startPage = safeIndex + 1
                        stripper.endPage = safeIndex + 1
                        stripper.writeText(doc, StringWriter())
                        words
                    }
                }.getOrDefault(emptyList())

                wordCache[safeIndex] = extracted
                extracted
            }
        }

    private fun collectWordsFromPositions(
        positions: List<TextPosition>,
        output: MutableList<NormalizedWordBox>
    ) {
        val builder = StringBuilder()
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var lastRightX = -1f
        var lastBaselineY = -1f
        var pageW = 1f
        var pageH = 1f

        fun flushWord() {
            if (builder.isNotEmpty() && maxX > minX && maxY > minY && pageW > 0f && pageH > 0f) {
                val nx = (minX / pageW).coerceIn(0f, 1f)
                val ny = (minY / pageH).coerceIn(0f, 1f)
                val nw = ((maxX - minX) / pageW).coerceIn(0.002f, 1f - nx)
                val nh = ((maxY - minY) / pageH).coerceIn(0.004f, 1f - ny)
                output += NormalizedWordBox(
                    text = builder.toString(),
                    rect = NormalizedRect(x = nx, y = ny, w = nw, h = nh)
                )
            }
            builder.clear()
            minX = Float.MAX_VALUE
            minY = Float.MAX_VALUE
            maxX = -Float.MAX_VALUE
            maxY = -Float.MAX_VALUE
        }

        for (tp in positions) {
            val ch = tp.unicode.orEmpty()
            pageW = tp.pageWidth.takeIf { it > 0f } ?: pageW
            pageH = tp.pageHeight.takeIf { it > 0f } ?: pageH

            if (ch.isBlank()) {
                flushWord()
                lastRightX = -1f
                continue
            }

            val glyphH = tp.heightDir.coerceAtLeast(4f)
            val spaceThreshold = max(tp.widthOfSpace * 0.55f, glyphH * 0.32f)
            val lineMoved = lastBaselineY >= 0f && abs(tp.yDirAdj - lastBaselineY) > glyphH * 0.65f
            val wordGap = lastRightX >= 0f && (tp.xDirAdj - lastRightX) > spaceThreshold

            if (builder.isNotEmpty() && (lineMoved || wordGap)) {
                flushWord()
            }

            val left = tp.xDirAdj
            val right = tp.xDirAdj + tp.widthDirAdj.coerceAtLeast(1f)
            val top = (tp.yDirAdj - glyphH * 1.12f).coerceAtLeast(0f)
            val bottom = tp.yDirAdj + glyphH * 0.28f

            builder.append(ch)
            minX = min(minX, left)
            maxX = max(maxX, right)
            minY = min(minY, top)
            maxY = max(maxY, bottom)
            lastRightX = right
            lastBaselineY = tp.yDirAdj
        }

        flushWord()
    }

    override fun close() {
        bitmapCache.evictAll()
        runCatching { pdDocument?.close() }
        pdDocument = null
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
    }
}
