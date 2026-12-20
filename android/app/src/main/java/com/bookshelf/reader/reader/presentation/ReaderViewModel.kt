package com.bookshelf.reader.reader.presentation

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bookshelf.reader.bookshelf.domain.BookshelfRepository
import com.bookshelf.reader.reader.data.PdfDocumentEngine
import com.bookshelf.reader.reader.domain.BookBookmark
import com.bookshelf.reader.reader.domain.HighlightGeometry
import com.bookshelf.reader.reader.domain.HighlightPaletteColor
import com.bookshelf.reader.reader.domain.HighlightToolMode
import com.bookshelf.reader.reader.domain.NormalizedWordBox
import com.bookshelf.reader.reader.domain.PageHighlight
import com.bookshelf.reader.reader.domain.ReaderRepository
import com.bookshelf.reader.reader.domain.ReaderThemeMode
import com.bookshelf.reader.reader.domain.ReaderTransitionMode
import com.bookshelf.reader.streak.data.SilentStreakManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReaderUiState(
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val themeMode: ReaderThemeMode = ReaderThemeMode.ORIGINAL,
    val transitionMode: ReaderTransitionMode = ReaderTransitionMode.PAGE_CURL,
    val toolMode: HighlightToolMode = HighlightToolMode.NONE,
    val activeColor: HighlightPaletteColor = HighlightPaletteColor.AMBER,
    val bookmarks: List<BookBookmark> = emptyList(),
    val highlights: List<PageHighlight> = emptyList(),
    val highlightsByPage: Map<Int, List<PageHighlight>> = emptyMap(),
    val currentPageWords: List<NormalizedWordBox> = emptyList(),
    val showChrome: Boolean = true,
    val showAnnotationsSheet: Boolean = false,
    val bannerMessage: String? = null
) {
    val isCurrentPageBookmarked: Boolean
        get() = bookmarks.any { it.pageNumber == currentPage }
}

private data class LocalReaderState(
    val currentPage: Int,
    val totalPages: Int = 0,
    val toolMode: HighlightToolMode = HighlightToolMode.NONE,
    val activeColor: HighlightPaletteColor = HighlightPaletteColor.AMBER,
    val currentPageWords: List<NormalizedWordBox> = emptyList(),
    val showChrome: Boolean = true,
    val showAnnotationsSheet: Boolean = false,
    val bannerMessage: String? = null
)

class ReaderViewModel(
    private val userId: String,
    private val bookId: String,
    initialPage: Int,
    private val readerRepository: ReaderRepository,
    private val bookshelfRepository: BookshelfRepository,
    private val streakManager: SilentStreakManager
) : ViewModel() {

    companion object {
        private const val INACTIVITY_TIMEOUT_MS = 180_000L // 3 minutes without interaction pauses clock
        private const val CHUNK_FLUSH_SECONDS = 60

        fun factory(
            userId: String,
            bookId: String,
            initialPage: Int,
            readerRepository: ReaderRepository,
            bookshelfRepository: BookshelfRepository,
            streakManager: SilentStreakManager
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReaderViewModel(
                    userId = userId,
                    bookId = bookId,
                    initialPage = initialPage,
                    readerRepository = readerRepository,
                    bookshelfRepository = bookshelfRepository,
                    streakManager = streakManager
                ) as T
            }
        }
    }

    private val local = MutableStateFlow(LocalReaderState(currentPage = initialPage.coerceAtLeast(0)))

    @Volatile
    private var lastInteractionRealtimeMs: Long = SystemClock.elapsedRealtime()
    private var unflushedActiveSeconds: Int = 0
    private var activeEngine: PdfDocumentEngine? = null

    val uiState: StateFlow<ReaderUiState> = combine(
        local,
        readerRepository.observeThemeMode(),
        readerRepository.observeTransitionMode(),
        readerRepository.observeBookmarks(userId, bookId),
        readerRepository.observeHighlights(userId, bookId)
    ) { loc, theme, transition, bookmarks, highlights ->
        ReaderUiState(
            currentPage = loc.currentPage,
            totalPages = loc.totalPages,
            themeMode = theme,
            transitionMode = transition,
            toolMode = loc.toolMode,
            activeColor = loc.activeColor,
            bookmarks = bookmarks,
            highlights = highlights,
            highlightsByPage = highlights.groupBy { it.pageNumber },
            currentPageWords = loc.currentPageWords,
            showChrome = loc.showChrome,
            showAnnotationsSheet = loc.showAnnotationsSheet,
            bannerMessage = loc.bannerMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ReaderUiState(currentPage = initialPage.coerceAtLeast(0))
    )

    init {
        viewModelScope.launch {
            readerRepository.syncBookAnnotations(userId, bookId)
        }
    }

    fun attachDocumentEngine(engine: PdfDocumentEngine) {
        activeEngine = engine
        val count = engine.pageCount
        val clampedPage = local.value.currentPage.coerceIn(0, (count - 1).coerceAtLeast(0))
        local.update { it.copy(totalPages = count, currentPage = clampedPage) }

        viewModelScope.launch {
            readerRepository.backfillBookPageCount(bookId, count)
            bookshelfRepository.updateReadingPosition(userId, bookId, clampedPage, count)
        }

        if (local.value.toolMode == HighlightToolMode.TEXT) {
            loadWordsForPage(clampedPage)
        }
    }

    fun onPageSelected(newPage: Int) {
        val total = local.value.totalPages
        if (total <= 0) return
        val clamped = newPage.coerceIn(0, total - 1)
        if (clamped == local.value.currentPage) return

        recordUserInteraction()
        local.update { it.copy(currentPage = clamped, currentPageWords = emptyList(), bannerMessage = null) }

        viewModelScope.launch {
            bookshelfRepository.updateReadingPosition(userId, bookId, clamped, total)
        }

        if (local.value.toolMode == HighlightToolMode.TEXT) {
            loadWordsForPage(clamped)
        }
    }

    fun setThemeMode(mode: ReaderThemeMode) {
        recordUserInteraction()
        viewModelScope.launch { readerRepository.setThemeMode(mode) }
    }

    fun setTransitionMode(mode: ReaderTransitionMode) {
        recordUserInteraction()
        viewModelScope.launch { readerRepository.setTransitionMode(mode) }
    }

    fun setHighlightToolMode(mode: HighlightToolMode) {
        recordUserInteraction()
        val toggled = if (local.value.toolMode == mode) HighlightToolMode.NONE else mode
        local.update { it.copy(toolMode = toggled, bannerMessage = null) }
        if (toggled == HighlightToolMode.TEXT) {
            loadWordsForPage(local.value.currentPage)
        }
    }

    fun setHighlightColor(color: HighlightPaletteColor) {
        recordUserInteraction()
        local.update { it.copy(activeColor = color) }
    }

    fun toggleCurrentPageBookmark() {
        recordUserInteraction()
        val page = local.value.currentPage
        viewModelScope.launch {
            readerRepository.toggleBookmark(userId, bookId, page)
        }
    }

    fun deleteBookmark(bookmarkId: String) {
        recordUserInteraction()
        viewModelScope.launch {
            readerRepository.deleteBookmark(userId, bookmarkId)
        }
    }

    fun createHighlight(mode: String, selectedText: String?, geometry: HighlightGeometry) {
        recordUserInteraction()
        val page = local.value.currentPage
        val colorHex = local.value.activeColor.hex
        viewModelScope.launch {
            readerRepository.addHighlight(
                userId = userId,
                bookId = bookId,
                pageNumber = page,
                mode = mode,
                colorHex = colorHex,
                selectedText = selectedText,
                geometry = geometry
            )
        }
    }

    fun deleteHighlight(highlightId: String) {
        recordUserInteraction()
        viewModelScope.launch {
            readerRepository.deleteHighlight(userId, highlightId)
        }
    }

    fun onNoDigitalTextDetected() {
        local.update {
            it.copy(
                toolMode = HighlightToolMode.FREEHAND,
                bannerMessage = "Scanned page detected — switched to Freehand Marker."
            )
        }
    }

    fun toggleChrome() {
        local.update { it.copy(showChrome = !it.showChrome) }
    }

    fun setAnnotationsSheetVisible(visible: Boolean) {
        recordUserInteraction()
        local.update { it.copy(showAnnotationsSheet = visible) }
    }

    fun recordUserInteraction() {
        lastInteractionRealtimeMs = SystemClock.elapsedRealtime()
    }

    /**
     * Invoked once per second while the Reader screen is foregrounded (RESUMED).
     * Automatically pauses counting if the user has not interacted for 3 minutes.
     */
    fun onForegroundSecondTick() {
        val idleMs = SystemClock.elapsedRealtime() - lastInteractionRealtimeMs
        if (idleMs > INACTIVITY_TIMEOUT_MS) {
            return
        }

        unflushedActiveSeconds += 1
        if (unflushedActiveSeconds >= CHUNK_FLUSH_SECONDS) {
            val chunkSeconds = unflushedActiveSeconds
            unflushedActiveSeconds = 0
            viewModelScope.launch {
                streakManager.recordActiveReadingChunk(userId, bookId, chunkSeconds)
            }
        }
    }

    fun flushRemainingActiveSeconds() {
        val remaining = unflushedActiveSeconds
        unflushedActiveSeconds = 0
        if (remaining >= 5) {
            viewModelScope.launch {
                withContext(NonCancellable) {
                    streakManager.recordActiveReadingChunk(userId, bookId, remaining)
                }
            }
        }
    }

    private fun loadWordsForPage(pageIndex: Int) {
        val engine = activeEngine ?: return
        viewModelScope.launch {
            val words = engine.extractWordBoxes(pageIndex)
            if (local.value.currentPage == pageIndex) {
                local.update { it.copy(currentPageWords = words) }
            }
        }
    }
}
