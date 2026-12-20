package com.bookshelf.reader.reader.presentation.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.bookshelf.reader.reader.data.PdfDocumentEngine
import com.bookshelf.reader.reader.domain.HighlightGeometry
import com.bookshelf.reader.reader.domain.HighlightToolMode
import com.bookshelf.reader.reader.domain.NormalizedWordBox
import com.bookshelf.reader.reader.domain.PageHighlight
import com.bookshelf.reader.reader.domain.ReaderThemeMode
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun PageCurlReaderViewport(
    engine: PdfDocumentEngine,
    currentPage: Int,
    totalPages: Int,
    renderWidthPx: Int,
    themeMode: ReaderThemeMode,
    toolMode: HighlightToolMode,
    activeColorHex: String,
    highlightsByPage: Map<Int, List<PageHighlight>>,
    currentPageWords: List<NormalizedWordBox>,
    onPageSelected: (Int) -> Unit,
    onToggleChrome: () -> Unit,
    onUserInteraction: () -> Unit,
    onCreateHighlight: (mode: String, selectedText: String?, geometry: HighlightGeometry) -> Unit,
    onNoDigitalTextWarning: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val curlAnim = remember(currentPage) { Animatable(0f) }

    var currentBmp by remember(currentPage, renderWidthPx) { mutableStateOf<Bitmap?>(null) }
    var nextBmp by remember(currentPage, renderWidthPx) { mutableStateOf<Bitmap?>(null) }
    var prevBmp by remember(currentPage, renderWidthPx) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(engine, currentPage, totalPages, renderWidthPx) {
        currentBmp = runCatching { engine.renderPage(currentPage, renderWidthPx) }.getOrNull()
        nextBmp = if (currentPage + 1 < totalPages) {
            runCatching { engine.renderPage(currentPage + 1, renderWidthPx) }.getOrNull()
        } else {
            null
        }
        prevBmp = if (currentPage - 1 >= 0) {
            runCatching { engine.renderPage(currentPage - 1, renderWidthPx) }.getOrNull()
        } else {
            null
        }
    }

    val colorFilter = remember(themeMode) { buildReaderColorFilter(themeMode) }
    val flapPaperColor = remember(themeMode) {
        when (themeMode) {
            ReaderThemeMode.ORIGINAL -> Color(0xFFF3EFE4)
            ReaderThemeMode.SEPIA -> Color(0xFFE8DAC0)
            ReaderThemeMode.DARK -> Color(0xFF282420)
        }
    }

    suspend fun animateNextPage() {
        if (currentPage + 1 >= totalPages) return
        onUserInteraction()
        curlAnim.animateTo(1f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
        onPageSelected(currentPage + 1)
    }

    suspend fun animatePrevPage() {
        if (currentPage <= 0) return
        onUserInteraction()
        curlAnim.animateTo(-1f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
        onPageSelected(currentPage - 1)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        val activeBitmap = currentBmp
        if (activeBitmap == null) {
            CircularProgressIndicator()
        } else {
            val interactiveGesturesModifier = if (toolMode == HighlightToolMode.NONE) {
                Modifier
                    .pointerInput(currentPage, totalPages) {
                        detectTapGestures { tapOffset ->
                            val relX = tapOffset.x / size.width.coerceAtLeast(1)
                            when {
                                relX < 0.24f && currentPage > 0 -> scope.launch { animatePrevPage() }
                                relX > 0.76f && currentPage + 1 < totalPages -> scope.launch { animateNextPage() }
                                else -> {
                                    onUserInteraction()
                                    onToggleChrome()
                                }
                            }
                        }
                    }
                    .pointerInput(currentPage, totalPages) {
                        detectHorizontalDragGestures(
                            onDragStart = { onUserInteraction() },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val delta = -dragAmount / size.width.coerceAtLeast(1).toFloat()
                                val candidate = curlAnim.value + delta * 1.25f
                                val minBound = if (currentPage > 0) -1f else 0f
                                val maxBound = if (currentPage + 1 < totalPages) 1f else 0f
                                val clamped = candidate.coerceIn(minBound, maxBound)
                                scope.launch { curlAnim.snapTo(clamped) }
                            },
                            onDragEnd = {
                                scope.launch {
                                    val v = curlAnim.value
                                    when {
                                        v > 0.24f && currentPage + 1 < totalPages -> {
                                            curlAnim.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
                                            onPageSelected(currentPage + 1)
                                        }
                                        v < -0.24f && currentPage > 0 -> {
                                            curlAnim.animateTo(-1f, tween(240, easing = FastOutSlowInEasing))
                                            onPageSelected(currentPage - 1)
                                        }
                                        else -> {
                                            curlAnim.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
                                        }
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch { curlAnim.animateTo(0f, tween(200)) }
                            }
                        )
                    }
            } else {
                Modifier
            }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .then(interactiveGesturesModifier)
            ) {
                val pageRect = computeFittedPageRect(size, activeBitmap.width, activeBitmap.height)
                if (pageRect.isEmpty) return@Canvas

                val c = curlAnim.value
                val currentHighlights = highlightsByPage[currentPage].orEmpty()

                when {
                    c > 0.002f && nextBmp != null -> {
                        // Turning forward: current page curls right-to-left revealing next page
                        drawCurledTurn(
                            pageRect = pageRect,
                            topPageBmp = activeBitmap,
                            topHighlights = currentHighlights,
                            bottomPageBmp = nextBmp!!,
                            bottomHighlights = highlightsByPage[currentPage + 1].orEmpty(),
                            progress = c.coerceIn(0f, 1f),
                            colorFilter = colorFilter,
                            flapPaperColor = flapPaperColor
                        )
                    }
                    c < -0.002f && prevBmp != null -> {
                        // Turning backward: previous page uncurls left-to-right over current page
                        val reverseProgress = (1f + c).coerceIn(0f, 1f)
                        drawCurledTurn(
                            pageRect = pageRect,
                            topPageBmp = prevBmp!!,
                            topHighlights = highlightsByPage[currentPage - 1].orEmpty(),
                            bottomPageBmp = activeBitmap,
                            bottomHighlights = currentHighlights,
                            progress = reverseProgress,
                            colorFilter = colorFilter,
                            flapPaperColor = flapPaperColor
                        )
                    }
                    else -> {
                        drawFittedBitmap(activeBitmap, pageRect, colorFilter)
                        drawPageHighlights(pageRect, currentHighlights)
                    }
                }
            }

            HighlightGestureOverlay(
                bitmapWidth = activeBitmap.width,
                bitmapHeight = activeBitmap.height,
                toolMode = toolMode,
                activeColorHex = activeColorHex,
                wordBoxes = currentPageWords,
                onUserInteraction = onUserInteraction,
                onCreateHighlight = onCreateHighlight,
                onNoDigitalTextWarning = onNoDigitalTextWarning
            )
        }
    }
}

private fun DrawScope.drawCurledTurn(
    pageRect: Rect,
    topPageBmp: Bitmap,
    topHighlights: List<PageHighlight>,
    bottomPageBmp: Bitmap,
    bottomHighlights: List<PageHighlight>,
    progress: Float,
    colorFilter: ColorFilter?,
    flapPaperColor: Color
) {
    val foldX = pageRect.right - progress * pageRect.width
    val curveFactor = sin(progress * PI).toFloat().coerceIn(0f, 1f)
    val flapWidth = curveFactor * pageRect.width * 0.26f
    val flapRight = min(pageRect.right, foldX + flapWidth)

    // 1. Revealed underlying page on the right of the fold
    clipRect(
        left = foldX,
        top = pageRect.top,
        right = pageRect.right,
        bottom = pageRect.bottom
    ) {
        drawFittedBitmap(bottomPageBmp, pageRect, colorFilter)
        drawPageHighlights(pageRect, bottomHighlights)

        // Cast shadow falling from the curled flap onto the revealed page
        val shadowEnd = min(pageRect.right, flapRight + 26.dp.toPx() * curveFactor)
        if (shadowEnd > foldX) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.42f * curveFactor),
                        Color.Transparent
                    ),
                    startX = foldX,
                    endX = shadowEnd
                ),
                topLeft = Offset(foldX, pageRect.top),
                size = Size(shadowEnd - foldX, pageRect.height)
            )
        }
    }

    // 2. Remaining flat left portion of the turning top page
    if (foldX > pageRect.left) {
        clipRect(
            left = pageRect.left,
            top = pageRect.top,
            right = foldX,
            bottom = pageRect.bottom
        ) {
            drawFittedBitmap(topPageBmp, pageRect, colorFilter)
            drawPageHighlights(pageRect, topHighlights)

            // Subtle upward bend shadow approaching the fold crease
            val creaseLeft = (foldX - 18.dp.toPx() * curveFactor).coerceAtLeast(pageRect.left)
            if (foldX > creaseLeft) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.18f * curveFactor)
                        ),
                        startX = creaseLeft,
                        endX = foldX
                    ),
                    topLeft = Offset(creaseLeft, pageRect.top),
                    size = Size(foldX - creaseLeft, pageRect.height)
                )
            }
        }
    }

    // 3. Curled backside paper roll
    if (flapRight > foldX + 1f) {
        val actualFlapW = flapRight - foldX
        drawRect(
            color = flapPaperColor,
            topLeft = Offset(foldX, pageRect.top),
            size = Size(actualFlapW, pageRect.height)
        )

        // Cylindrical paper roll shading (bright spine specular -> soft paper curve -> dark lip)
        drawRect(
            brush = Brush.horizontalGradient(
                0.00f to Color.White.copy(alpha = 0.28f),
                0.22f to Color.Transparent,
                0.80f to Color.Black.copy(alpha = 0.12f),
                1.00f to Color.Black.copy(alpha = 0.32f),
                startX = foldX,
                endX = flapRight
            ),
            topLeft = Offset(foldX, pageRect.top),
            size = Size(actualFlapW, pageRect.height)
        )
    }
}

private fun DrawScope.drawFittedBitmap(
    bmp: Bitmap,
    destRect: Rect,
    colorFilter: ColorFilter?
) {
    drawImage(
        image = bmp.asImageBitmap(),
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(bmp.width, bmp.height),
        dstOffset = IntOffset(destRect.left.roundToInt(), destRect.top.roundToInt()),
        dstSize = IntSize(destRect.width.roundToInt(), destRect.height.roundToInt()),
        colorFilter = colorFilter
    )
}
