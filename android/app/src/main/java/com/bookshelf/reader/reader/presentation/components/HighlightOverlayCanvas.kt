package com.bookshelf.reader.reader.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import com.bookshelf.reader.bookshelf.presentation.components.parseHexColor
import com.bookshelf.reader.reader.domain.HighlightGeometry
import com.bookshelf.reader.reader.domain.HighlightToolMode
import com.bookshelf.reader.reader.domain.NormalizedPoint
import com.bookshelf.reader.reader.domain.NormalizedRect
import com.bookshelf.reader.reader.domain.NormalizedWordBox
import com.bookshelf.reader.reader.domain.PageHighlight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

fun DrawScope.drawPageHighlights(
    pageRect: Rect,
    highlights: List<PageHighlight>
) {
    if (pageRect.isEmpty || highlights.isEmpty()) return

    for (hl in highlights) {
        val baseColor = parseHexColor(hl.colorHex, Color(0xFFFFEB3B))
        drawGeometry(
            pageRect = pageRect,
            geometry = hl.geometry,
            fillColor = baseColor.copy(alpha = 0.36f),
            strokeColor = baseColor.copy(alpha = 0.42f)
        )
    }
}

private fun DrawScope.drawGeometry(
    pageRect: Rect,
    geometry: HighlightGeometry,
    fillColor: Color,
    strokeColor: Color
) {
    // 1. Digital text highlight rectangles
    for (r in geometry.rects) {
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(
                x = pageRect.left + r.x * pageRect.width,
                y = pageRect.top + r.y * pageRect.height
            ),
            size = Size(
                width = r.w * pageRect.width,
                height = r.h * pageRect.height
            ),
            cornerRadius = CornerRadius(3f, 3f)
        )
    }

    // 2. Freehand marker stroke points
    val pts = geometry.points
    if (pts.size >= 2) {
        val path = Path()
        val first = pts.first()
        path.moveTo(
            pageRect.left + first.x * pageRect.width,
            pageRect.top + first.y * pageRect.height
        )
        for (i in 1 until pts.size) {
            val p = pts[i]
            path.lineTo(
                pageRect.left + p.x * pageRect.width,
                pageRect.top + p.y * pageRect.height
            )
        }
        val strokePx = (geometry.strokeWidth * pageRect.width).coerceAtLeast(8f)
        drawPath(
            path = path,
            color = strokeColor,
            style = Stroke(
                width = strokePx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
fun HighlightGestureOverlay(
    bitmapWidth: Int,
    bitmapHeight: Int,
    toolMode: HighlightToolMode,
    activeColorHex: String,
    wordBoxes: List<NormalizedWordBox>,
    onUserInteraction: () -> Unit,
    onCreateHighlight: (mode: String, selectedText: String?, geometry: HighlightGeometry) -> Unit,
    onNoDigitalTextWarning: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (toolMode == HighlightToolMode.NONE || bitmapWidth <= 0 || bitmapHeight <= 0) return

    var containerSize by remember { mutableStateOf(Size.Zero) }
    val freehandPoints = remember { mutableStateListOf<NormalizedPoint>() }
    var textStartIdx by remember { mutableStateOf<Int?>(null) }
    var textEndIdx by remember { mutableStateOf<Int?>(null) }

    val previewColor = remember(activeColorHex) {
        parseHexColor(activeColorHex, Color(0xFFFFEB3B))
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(toolMode, activeColorHex, wordBoxes, bitmapWidth, bitmapHeight) {
                detectDragGestures(
                    onDragStart = { offset ->
                        onUserInteraction()
                        val rect = computeFittedPageRect(
                            Size(size.width.toFloat(), size.height.toFloat()),
                            bitmapWidth,
                            bitmapHeight
                        )
                        if (rect.isEmpty || !rect.contains(offset)) return@detectDragGestures

                        val nx = ((offset.x - rect.left) / rect.width).coerceIn(0f, 1f)
                        val ny = ((offset.y - rect.top) / rect.height).coerceIn(0f, 1f)

                        if (toolMode == HighlightToolMode.TEXT) {
                            if (wordBoxes.isEmpty()) {
                                onNoDigitalTextWarning()
                                return@detectDragGestures
                            }
                            val idx = findNearestWordIndex(wordBoxes, nx, ny)
                            textStartIdx = idx
                            textEndIdx = idx
                        } else if (toolMode == HighlightToolMode.FREEHAND) {
                            freehandPoints.clear()
                            freehandPoints.add(NormalizedPoint(nx, ny))
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        onUserInteraction()
                        val rect = computeFittedPageRect(
                            Size(size.width.toFloat(), size.height.toFloat()),
                            bitmapWidth,
                            bitmapHeight
                        )
                        if (rect.isEmpty) return@detectDragGestures

                        val nx = ((change.position.x - rect.left) / rect.width).coerceIn(0f, 1f)
                        val ny = ((change.position.y - rect.top) / rect.height).coerceIn(0f, 1f)

                        if (toolMode == HighlightToolMode.TEXT && textStartIdx != null) {
                            val idx = findNearestWordIndex(wordBoxes, nx, ny)
                            if (idx != null) {
                                textEndIdx = idx
                            }
                        } else if (toolMode == HighlightToolMode.FREEHAND && freehandPoints.isNotEmpty()) {
                            val last = freehandPoints.last()
                            if (hypot(nx - last.x, ny - last.y) >= 0.004f) {
                                freehandPoints.add(NormalizedPoint(nx, ny))
                            }
                        }
                    },
                    onDragEnd = {
                        if (toolMode == HighlightToolMode.TEXT) {
                            val s = textStartIdx
                            val e = textEndIdx
                            if (s != null && e != null && wordBoxes.isNotEmpty()) {
                                val from = min(s, e).coerceIn(0, wordBoxes.lastIndex)
                                val to = max(s, e).coerceIn(0, wordBoxes.lastIndex)
                                val slice = wordBoxes.subList(from, to + 1)
                                val mergedRects = mergeLineRects(slice.map { it.rect })
                                val text = slice.joinToString(" ") { it.text }
                                if (mergedRects.isNotEmpty()) {
                                    onCreateHighlight(
                                        "text",
                                        text,
                                        HighlightGeometry(rects = mergedRects)
                                    )
                                }
                            }
                            textStartIdx = null
                            textEndIdx = null
                        } else if (toolMode == HighlightToolMode.FREEHAND) {
                            if (freehandPoints.size >= 2) {
                                onCreateHighlight(
                                    "freehand",
                                    null,
                                    HighlightGeometry(
                                        points = freehandPoints.toList(),
                                        strokeWidth = 0.022f
                                    )
                                )
                            }
                            freehandPoints.clear()
                        }
                    },
                    onDragCancel = {
                        textStartIdx = null
                        textEndIdx = null
                        freehandPoints.clear()
                    }
                )
            }
    ) {
        containerSize = size
        val pageRect = computeFittedPageRect(containerSize, bitmapWidth, bitmapHeight)
        if (pageRect.isEmpty) return@Canvas

        // Live selection preview while user drags
        if (toolMode == HighlightToolMode.TEXT) {
            val s = textStartIdx
            val e = textEndIdx
            if (s != null && e != null && wordBoxes.isNotEmpty()) {
                val from = min(s, e).coerceIn(0, wordBoxes.lastIndex)
                val to = max(s, e).coerceIn(0, wordBoxes.lastIndex)
                val merged = mergeLineRects(wordBoxes.subList(from, to + 1).map { it.rect })
                drawGeometry(
                    pageRect = pageRect,
                    geometry = HighlightGeometry(rects = merged),
                    fillColor = previewColor.copy(alpha = 0.44f),
                    strokeColor = previewColor.copy(alpha = 0.48f)
                )
            }
        } else if (toolMode == HighlightToolMode.FREEHAND && freehandPoints.size >= 2) {
            drawGeometry(
                pageRect = pageRect,
                geometry = HighlightGeometry(points = freehandPoints.toList(), strokeWidth = 0.022f),
                fillColor = previewColor.copy(alpha = 0.40f),
                strokeColor = previewColor.copy(alpha = 0.46f)
            )
        }
    }
}

private fun findNearestWordIndex(
    words: List<NormalizedWordBox>,
    nx: Float,
    ny: Float
): Int? {
    if (words.isEmpty()) return null
    var bestIdx: Int? = null
    var bestDist = Float.MAX_VALUE

    for (i in words.indices) {
        val r = words[i].rect
        val dx = when {
            nx < r.x -> r.x - nx
            nx > r.x + r.w -> nx - (r.x + r.w)
            else -> 0f
        }
        val dy = when {
            ny < r.y -> (r.y - ny) * 2.2f // Weight vertical line proximity strongly
            ny > r.y + r.h -> (ny - (r.y + r.h)) * 2.2f
            else -> 0f
        }
        val dist = hypot(dx, dy)
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = i
        }
    }

    return if (bestDist <= 0.14f) bestIdx else null
}

/**
 * Merges adjacent word boxes sitting on the same horizontal text baseline
 * into smooth continuous highlight bars.
 */
private fun mergeLineRects(rects: List<NormalizedRect>): List<NormalizedRect> {
    if (rects.isEmpty()) return emptyList()
    val merged = mutableListOf<NormalizedRect>()
    var current = rects.first()

    for (i in 1 until rects.size) {
        val next = rects[i]
        val sameLine = abs((next.y + next.h * 0.5f) - (current.y + current.h * 0.5f)) <= max(current.h, next.h) * 0.6f
        val closeHorizontally = next.x <= (current.x + current.w + 0.06f) && next.x >= current.x - 0.01f

        if (sameLine && closeHorizontally) {
            val minX = min(current.x, next.x)
            val minY = min(current.y, next.y)
            val maxX = max(current.x + current.w, next.x + next.w)
            val maxY = max(current.y + current.h, next.y + next.h)
            current = NormalizedRect(minX, minY, maxX - minX, maxY - minY)
        } else {
            merged += current
            current = next
        }
    }
    merged += current
    return merged
}
