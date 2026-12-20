package com.bookshelf.reader.bookshelf.presentation.components

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.domain.SpineTexture
import kotlin.random.Random

fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

fun computeSpineWidthDp(pageCount: Int?): Dp {
    val pages = (pageCount ?: 280).coerceIn(80, 1000)
    val normalized = (pages - 80f) / (1000f - 80f)
    return (34f + normalized * 26f).dp
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RealisticBookSpine(
    book: ShelfBook,
    isPulledOut: Boolean,
    maxSpineHeight: Dp = 188.dp,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spineWidth = remember(book.pageCount) { computeSpineWidthDp(book.pageCount) }
    val spineHeight = remember(book.spineStyle.heightRatio, maxSpineHeight) {
        (maxSpineHeight.value * book.spineStyle.heightRatio.coerceIn(0.90f, 1.03f)).dp
    }

    val baseColor = remember(book.spineStyle.baseColorHex) {
        parseHexColor(book.spineStyle.baseColorHex, Color(0xFF4A1C1C))
    }
    val foilColor = remember(book.spineStyle.foilColorHex) {
        parseHexColor(book.spineStyle.foilColorHex, Color(0xFFD4AF37))
    }

    // Precompute deterministic grain coordinates once per book ID
    val grainOffsets = remember(book.id) {
        val rng = Random(book.id.hashCode())
        List(70) {
            Triple(rng.nextFloat(), rng.nextFloat(), 0.04f + rng.nextFloat() * 0.07f)
        }
    }

    Box(
        modifier = modifier
            .width(spineWidth)
            .height(spineHeight)
            .alpha(if (isPulledOut) 0.12f else 1f)
            .semantics {
                contentDescription = "${book.title} by ${book.author}"
            }
            .combinedClickable(
                role = Role.Button,
                onClick = onTap,
                onLongClick = onLongPress
            )
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val topRadius = 3.dp.toPx()

            // 1. Solid bookbinding base
            drawRoundRect(
                color = baseColor,
                topLeft = Offset.Zero,
                size = Size(w, h),
                cornerRadius = CornerRadius(topRadius, topRadius)
            )

            // 2. Material micro-texture (leather pebble, woven linen, or aged paper)
            when (book.spineStyle.texture) {
                SpineTexture.LEATHER -> drawLeatherTexture(grainOffsets)
                SpineTexture.LINEN -> drawLinenWeave()
                SpineTexture.AGED_PAPER -> drawAgedPaperTexture(grainOffsets)
            }

            // 3. Cylindrical 3D spine curvature shading (darkened hinges + subtle crown sheen)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Black.copy(alpha = 0.45f),
                    0.16f to Color.Black.copy(alpha = 0.08f),
                    0.34f to Color.White.copy(alpha = 0.13f),
                    0.58f to Color.Transparent,
                    0.86f to Color.Black.copy(alpha = 0.14f),
                    1.00f to Color.Black.copy(alpha = 0.48f)
                ),
                size = Size(w, h),
                cornerRadius = CornerRadius(topRadius, topRadius)
            )

            // 4. Decorative binding bands / foil rules
            drawBindingBands(book.spineStyle.bandStyle, foilColor)

            // 5. Vertical embossed foil title along the spine
            drawVerticalSpineTitle(
                title = book.title,
                foilColor = foilColor
            )

            // 6. Collector's Edition volume number stamped near the foot of the spine
            book.formattedSeriesVolume?.let { volText ->
                drawSpineVolumeNumeral(
                    volumeLabel = volText,
                    foilColor = foilColor
                )
            }
        }
    }
}

private fun DrawScope.drawLeatherTexture(grainOffsets: List<Triple<Float, Float, Float>>) {
    val dotRadius = 1.1.dp.toPx()
    for ((nx, ny, alpha) in grainOffsets) {
        drawCircle(
            color = Color.Black.copy(alpha = alpha),
            radius = dotRadius,
            center = Offset(nx * size.width, ny * size.height)
        )
    }
}

private fun DrawScope.drawLinenWeave() {
    val step = 3.5.dp.toPx()
    var y = step
    while (y < size.height) {
        drawLine(
            color = Color.White.copy(alpha = 0.055f),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 0.8f
        )
        y += step
    }
    var x = step
    while (x < size.width) {
        drawLine(
            color = Color.Black.copy(alpha = 0.06f),
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = 0.8f
        )
        x += step
    }
}

private fun DrawScope.drawAgedPaperTexture(grainOffsets: List<Triple<Float, Float, Float>>) {
    for ((nx, ny, alpha) in grainOffsets) {
        drawCircle(
            color = Color(0xFFEBD9B4).copy(alpha = alpha * 0.85f),
            radius = 2.4.dp.toPx(),
            center = Offset(nx * size.width, ny * size.height)
        )
    }
}

private fun DrawScope.drawBindingBands(bandStyle: String, foilColor: Color) {
    val w = size.width
    val h = size.height
    val marginX = 2.dp.toPx()

    when (bandStyle) {
        "classic_ribbed" -> {
            val positions = listOf(0.09f, 0.18f, 0.82f, 0.91f)
            val ribHeight = 3.dp.toPx()
            for (pos in positions) {
                val y = h * pos
                // Raised leather cord highlight + drop shadow + fine foil rule
                drawRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(1f, y - ribHeight * 0.5f),
                    size = Size(w - 2f, ribHeight * 0.5f)
                )
                drawRect(
                    color = Color.Black.copy(alpha = 0.38f),
                    topLeft = Offset(1f, y),
                    size = Size(w - 2f, ribHeight * 0.6f)
                )
                drawLine(
                    color = foilColor.copy(alpha = 0.72f),
                    start = Offset(marginX, y - ribHeight * 0.6f),
                    end = Offset(w - marginX, y - ribHeight * 0.6f),
                    strokeWidth = 1.1.dp.toPx()
                )
            }
        }
        "vintage_frame" -> {
            val inset = 4.dp.toPx()
            drawRoundRect(
                color = foilColor.copy(alpha = 0.65f),
                topLeft = Offset(inset, h * 0.07f),
                size = Size(w - inset * 2, h * 0.86f),
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
            )
        }
        else -> {
            // double_rule / minimal
            val rules = listOf(0.10f, 0.125f, 0.875f, 0.90f)
            for (pos in rules) {
                val y = h * pos
                drawLine(
                    color = foilColor.copy(alpha = 0.78f),
                    start = Offset(marginX, y),
                    end = Offset(w - marginX, y),
                    strokeWidth = 1.1.dp.toPx()
                )
            }
        }
    }
}

private fun DrawScope.drawVerticalSpineTitle(title: String, foilColor: Color) {
    val availableLength = size.height * 0.58f
    if (availableLength <= 20f) return

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val textSizePx = (size.width * 0.33f).coerceIn(10.5.dp.toPx(), 14.5.dp.toPx())

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = foilColor.toArgb()
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.03f
        }

        val shadowPaint = TextPaint(textPaint).apply {
            color = android.graphics.Color.argb(170, 0, 0, 0)
        }

        val ellipsized = TextUtils.ellipsize(
            title,
            textPaint,
            availableLength,
            TextUtils.TruncateAt.END
        ).toString()

        native.save()
        native.translate(size.width * 0.52f, size.height * 0.50f)
        native.rotate(-90f)

        val fontMetrics = textPaint.fontMetrics
        val baselineOffset = -(fontMetrics.ascent + fontMetrics.descent) / 2f

        native.drawText(ellipsized, 1.2f, baselineOffset + 1.2f, shadowPaint)
        native.drawText(ellipsized, 0f, baselineOffset, textPaint)
        native.restore()
    }
}

private fun DrawScope.drawSpineVolumeNumeral(volumeLabel: String, foilColor: Color) {
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val numSizePx = (size.width * 0.27f).coerceIn(9.dp.toPx(), 12.dp.toPx())

        val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = foilColor.copy(alpha = 0.92f).toArgb()
            textSize = numSizePx
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val shadowPaint = TextPaint(numPaint).apply {
            color = android.graphics.Color.argb(165, 0, 0, 0)
        }

        val cx = size.width * 0.5f
        val cy = size.height * 0.955f
        native.drawText(volumeLabel, cx + 1f, cy + 1f, shadowPaint)
        native.drawText(volumeLabel, cx, cy, numPaint)
    }
}
