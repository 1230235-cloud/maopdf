package com.bookshelf.reader.reader.presentation.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.bookshelf.reader.reader.domain.ReaderThemeMode
import kotlin.math.min

fun buildReaderColorFilter(mode: ReaderThemeMode): ColorFilter? = when (mode) {
    ReaderThemeMode.ORIGINAL -> null
    ReaderThemeMode.SEPIA -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.95f, 0.02f, 0.00f, 0f, 4f,
                0.01f, 0.90f, 0.00f, 0f, 2f,
                0.00f, 0.02f, 0.78f, 0f, -4f,
                0.00f, 0.00f, 0.00f, 1f, 0f
            )
        )
    )
    ReaderThemeMode.DARK -> ColorFilter.colorMatrix(
        // Maps white (255,255,255) -> warm charcoal (24,22,20)
        // and black ink (0,0,0) -> warm parchment (228,221,206)
        ColorMatrix(
            floatArrayOf(
                -0.80f, 0f, 0f, 0f, 228f,
                0f, -0.78f, 0f, 0f, 221f,
                0f, 0f, -0.73f, 0f, 206f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
}

fun readerCanvasBackdropColor(mode: ReaderThemeMode): Color = when (mode) {
    ReaderThemeMode.ORIGINAL -> Color(0xFF1E1915)
    ReaderThemeMode.SEPIA -> Color(0xFF261D14)
    ReaderThemeMode.DARK -> Color(0xFF0E0D0C)
}

/**
 * Computes the exact destination rectangle where a page image of [bitmapWidth] x [bitmapHeight]
 * sits inside [containerSize] under ContentScale.Fit.
 */
fun computeFittedPageRect(
    containerSize: Size,
    bitmapWidth: Int,
    bitmapHeight: Int
): Rect {
    if (containerSize.width <= 0f || containerSize.height <= 0f || bitmapWidth <= 0 || bitmapHeight <= 0) {
        return Rect.Zero
    }
    val scale = min(
        containerSize.width / bitmapWidth.toFloat(),
        containerSize.height / bitmapHeight.toFloat()
    )
    val drawnW = bitmapWidth * scale
    val drawnH = bitmapHeight * scale
    val left = (containerSize.width - drawnW) * 0.5f
    val top = (containerSize.height - drawnH) * 0.5f
    return Rect(Offset(left, top), Size(drawnW, drawnH))
}
