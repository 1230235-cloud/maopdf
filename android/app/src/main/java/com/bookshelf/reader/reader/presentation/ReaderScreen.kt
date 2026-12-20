package com.bookshelf.reader.reader.presentation

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.Swipe
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.bookshelf.reader.bookshelf.presentation.components.parseHexColor
import com.bookshelf.reader.core.ui.theme.BrassAccent
import com.bookshelf.reader.reader.data.PdfDocumentEngine
import com.bookshelf.reader.reader.domain.HighlightGeometry
import com.bookshelf.reader.reader.domain.HighlightPaletteColor
import com.bookshelf.reader.reader.domain.HighlightToolMode
import com.bookshelf.reader.reader.domain.NormalizedWordBox
import com.bookshelf.reader.reader.domain.PageHighlight
import com.bookshelf.reader.reader.domain.ReaderThemeMode
import com.bookshelf.reader.reader.domain.ReaderTransitionMode
import com.bookshelf.reader.reader.presentation.components.AnnotationsBottomSheet
import com.bookshelf.reader.reader.presentation.components.HighlightGestureOverlay
import com.bookshelf.reader.reader.presentation.components.PageCurlReaderViewport
import com.bookshelf.reader.reader.presentation.components.buildReaderColorFilter
import com.bookshelf.reader.reader.presentation.components.computeFittedPageRect
import com.bookshelf.reader.reader.presentation.components.drawPageHighlights
import com.bookshelf.reader.reader.presentation.components.readerCanvasBackdropColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(
    bookTitle: String,
    localPdfPath: String,
    viewModel: ReaderViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val renderWidthPx = with(density) { (configuration.screenWidthDp.dp * 1.6f).roundToPx() }

    var engine by remember(localPdfPath) { mutableStateOf<PdfDocumentEngine?>(null) }
    var loadError by remember(localPdfPath) { mutableStateOf<String?>(null) }

    // Open PDF engine and clean up safely on exit
    DisposableEffect(localPdfPath) {
        val opened = runCatching { PdfDocumentEngine(File(localPdfPath)) }
        opened.onSuccess {
            engine = it
            viewModel.attachDocumentEngine(it)
        }.onFailure {
            loadError = it.message ?: "Unable to open PDF file."
        }

        onDispose {
            viewModel.flushRemainingActiveSeconds()
            engine?.close()
            engine = null
        }
    }

    // Flush active reading time immediately whenever the app moves to background
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.flushRemainingActiveSeconds()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Silent active-reading ticker (runs strictly while screen is RESUMED)
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(1_000L)
                viewModel.onForegroundSecondTick()
            }
        }
    }

    val backdropColor = remember(state.themeMode) { readerCanvasBackdropColor(state.themeMode) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backdropColor)
    ) {
        when {
            loadError != null -> {
                Text(
                    text = loadError.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
            engine == null || state.totalPages <= 0 -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
            else -> {
                val activeEngine = engine!!
                if (state.transitionMode == ReaderTransitionMode.PAGE_CURL) {
                    PageCurlReaderViewport(
                        engine = activeEngine,
                        currentPage = state.currentPage,
                        totalPages = state.totalPages,
                        renderWidthPx = renderWidthPx,
                        themeMode = state.themeMode,
                        toolMode = state.toolMode,
                        activeColorHex = state.activeColor.hex,
                        highlightsByPage = state.highlightsByPage,
                        currentPageWords = state.currentPageWords,
                        onPageSelected = viewModel::onPageSelected,
                        onToggleChrome = viewModel::toggleChrome,
                        onUserInteraction = viewModel::recordUserInteraction,
                        onCreateHighlight = viewModel::createHighlight,
                        onNoDigitalTextWarning = viewModel::onNoDigitalTextDetected,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CleanSwipeReaderViewport(
                        engine = activeEngine,
                        currentPage = state.currentPage,
                        totalPages = state.totalPages,
                        renderWidthPx = renderWidthPx,
                        themeMode = state.themeMode,
                        toolMode = state.toolMode,
                        activeColorHex = state.activeColor.hex,
                        highlightsByPage = state.highlightsByPage,
                        currentPageWords = state.currentPageWords,
                        onPageSelected = viewModel::onPageSelected,
                        onToggleChrome = viewModel::toggleChrome,
                        onUserInteraction = viewModel::recordUserInteraction,
                        onCreateHighlight = viewModel::createHighlight,
                        onNoDigitalTextWarning = viewModel::onNoDigitalTextDetected,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Top Chrome Bar
                AnimatedVisibility(
                    visible = state.showChrome,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        viewModel.flushRemainingActiveSeconds()
                                        onBack()
                                    }
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back to bookshelf"
                                    )
                                }

                                Text(
                                    text = bookTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )

                                IconButton(onClick = viewModel::toggleCurrentPageBookmark) {
                                    Icon(
                                        imageVector = if (state.isCurrentPageBookmarked) {
                                            Icons.Default.Bookmark
                                        } else {
                                            Icons.Default.BookmarkBorder
                                        },
                                        contentDescription = "Toggle bookmark",
                                        tint = if (state.isCurrentPageBookmarked) {
                                            BrassAccent
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }

                                IconButton(onClick = { viewModel.setAnnotationsSheetVisible(true) }) {
                                    Icon(
                                        imageVector = Icons.Default.CollectionsBookmark,
                                        contentDescription = "Bookmarks and highlights"
                                    )
                                }
                            }

                            state.bannerMessage?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BrassAccent,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // Bottom Control Deck (Page slider + Mode toggles + Highlighter palette)
                AnimatedVisibility(
                    visible = state.showChrome,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // 1. Page indicator & scrub slider
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "${state.currentPage + 1} / ${state.totalPages}",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                if (state.totalPages > 1) {
                                    Slider(
                                        value = state.currentPage.toFloat(),
                                        onValueChange = { viewModel.onPageSelected(it.roundToInt()) },
                                        valueRange = 0f..(state.totalPages - 1).toFloat(),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            // 2. Transition mode + Reading theme chips
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = state.transitionMode == ReaderTransitionMode.PAGE_CURL,
                                        onClick = { viewModel.setTransitionMode(ReaderTransitionMode.PAGE_CURL) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.AutoStories,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Curl") }
                                    )
                                    FilterChip(
                                        selected = state.transitionMode == ReaderTransitionMode.CLEAN_SWIPE,
                                        onClick = { viewModel.setTransitionMode(ReaderTransitionMode.CLEAN_SWIPE) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Swipe,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Swipe") }
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    ReaderThemeMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = state.themeMode == mode,
                                            onClick = { viewModel.setThemeMode(mode) },
                                            label = { Text(mode.displayName) }
                                        )
                                    }
                                }
                            }

                            // 3. Highlighter Tools (Digital Text vs Freehand Marker) + Color Swatches
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = state.toolMode == HighlightToolMode.TEXT,
                                        onClick = { viewModel.setHighlightToolMode(HighlightToolMode.TEXT) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.FormatColorText,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Text") }
                                    )
                                    FilterChip(
                                        selected = state.toolMode == HighlightToolMode.FREEHAND,
                                        onClick = { viewModel.setHighlightToolMode(HighlightToolMode.FREEHAND) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Brush,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Marker") }
                                    )
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    HighlightPaletteColor.entries.forEach { swatch ->
                                        val color = remember(swatch.hex) {
                                            parseHexColor(swatch.hex, Color.Yellow)
                                        }
                                        val isSelected = state.activeColor == swatch
                                        Box(
                                            modifier = Modifier
                                                .size(if (isSelected) 26.dp else 22.dp)
                                                .clip(CircleShape)
                                                .background(color)
                                                .border(
                                                    width = if (isSelected) 2.5.dp else 1.dp,
                                                    color = if (isSelected) Color.White else Color.Black.copy(alpha = 0.4f),
                                                    shape = CircleShape
                                                )
                                                .clickable { viewModel.setHighlightColor(swatch) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.showAnnotationsSheet) {
                    AnnotationsBottomSheet(
                        bookmarks = state.bookmarks,
                        highlights = state.highlights,
                        onSelectPage = viewModel::onPageSelected,
                        onDeleteBookmark = viewModel::deleteBookmark,
                        onDeleteHighlight = viewModel::deleteHighlight,
                        onDismiss = { viewModel.setAnnotationsSheetVisible(false) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CleanSwipeReaderViewport(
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
    val pagerState = rememberPagerState(
        initialPage = currentPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0)),
        pageCount = { totalPages }
    )

    // Keep Pager in sync when jumping via Slider / Bookmarks / Highlights
    LaunchedEffect(currentPage) {
        if (pagerState.settledPage != currentPage && currentPage in 0 until totalPages) {
            pagerState.scrollToPage(currentPage)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                onPageSelected(settled)
            }
    }

    HorizontalPager(
        state = pagerState,
        userScrollEnabled = toolMode == HighlightToolMode.NONE,
        modifier = modifier
    ) { pageIdx ->
        var bmp by remember(pageIdx, renderWidthPx) { mutableStateOf<Bitmap?>(null) }
        var zoom by remember(pageIdx, toolMode) { mutableFloatStateOf(1f) }
        var pan by remember(pageIdx, toolMode) { mutableStateOf(Offset.Zero) }
        val colorFilter = remember(themeMode) { buildReaderColorFilter(themeMode) }

        LaunchedEffect(engine, pageIdx, renderWidthPx) {
            bmp = runCatching { engine.renderPage(pageIdx, renderWidthPx) }.getOrNull()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
            contentAlignment = Alignment.Center
        ) {
            val pageBitmap = bmp
            if (pageBitmap == null) {
                CircularProgressIndicator()
            } else {
                val zoomModifier = if (toolMode == HighlightToolMode.NONE) {
                    Modifier
                        .pointerInput(pageIdx) {
                            detectTapGestures(
                                onTap = {
                                    onUserInteraction()
                                    onToggleChrome()
                                },
                                onDoubleTap = {
                                    onUserInteraction()
                                    if (zoom > 1.05f) {
                                        zoom = 1f
                                        pan = Offset.Zero
                                    } else {
                                        zoom = 2.2f
                                    }
                                }
                            )
                        }
                        .pointerInput(pageIdx) {
                            detectTransformGestures { _, panChange, zoomChange, _ ->
                                if (zoomChange != 1f || zoom > 1.02f) {
                                    onUserInteraction()
                                    val nextZoom = (zoom * zoomChange).coerceIn(1f, 4f)
                                    zoom = nextZoom
                                    pan = if (nextZoom <= 1.02f) Offset.Zero else pan + panChange
                                }
                            }
                        }
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(zoomModifier)
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = pan.x
                            translationY = pan.y
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val pageRect = computeFittedPageRect(size, pageBitmap.width, pageBitmap.height)
                        if (!pageRect.isEmpty) {
                            drawImage(
                                image = pageBitmap.asImageBitmap(),
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(pageBitmap.width, pageBitmap.height),
                                dstOffset = IntOffset(pageRect.left.roundToInt(), pageRect.top.roundToInt()),
                                dstSize = IntSize(pageRect.width.roundToInt(), pageRect.height.roundToInt()),
                                colorFilter = colorFilter
                            )
                            drawPageHighlights(pageRect, highlightsByPage[pageIdx].orEmpty())
                        }
                    }

                    if (pageIdx == currentPage && toolMode != HighlightToolMode.NONE) {
                        HighlightGestureOverlay(
                            bitmapWidth = pageBitmap.width,
                            bitmapHeight = pageBitmap.height,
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
        }
    }
}
