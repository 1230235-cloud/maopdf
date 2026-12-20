package com.bookshelf.reader.bookshelf.presentation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bookshelf.reader.bookshelf.domain.AdminAccountSummary
import com.bookshelf.reader.bookshelf.domain.AdminBookMetadataDraft
import com.bookshelf.reader.bookshelf.domain.BookshelfRepository
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.domain.ShelfSection
import com.bookshelf.reader.bookshelf.domain.ShelfSortMode
import com.bookshelf.reader.bookshelf.domain.StreakBadge
import com.bookshelf.reader.streak.data.SilentStreakManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PullOutSelection(
    val bookId: String,
    val forceDetailSheet: Boolean,
    val isReturningFromReader: Boolean = false
)

data class BookshelfUiState(
    val sections: List<ShelfSection> = emptyList(),
    val allBooksById: Map<String, ShelfBook> = emptyMap(),
    val existingSagas: List<String> = emptyList(),
    val sortMode: ShelfSortMode = ShelfSortMode.ALPHABETICAL,
    val searchQuery: String = "",
    val streak: StreakBadge = StreakBadge(),
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
    val activePullOut: PullOutSelection? = null,
    val isDownloading: Boolean = false,
    val isSavingAdmin: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadError: String? = null,
    val showAdminAccountsSheet: Boolean = false,
    val adminAccounts: List<AdminAccountSummary> = emptyList(),
    val isLoadingAdminAccounts: Boolean = false,
    val adminAccountsStatus: String? = null,
    val pendingUploadUri: Uri? = null,
    val pendingUploadFileName: String = "",
    val pendingUploadSizeBytes: Long? = null,
    val isUploadingBook: Boolean = false,
    val uploadBookProgress: Float = 0f,
    val uploadBookError: String? = null
) {
    val pulledOutBook: ShelfBook?
        get() = activePullOut?.let { allBooksById[it.bookId] }
}

private data class TransientState(
    val searchQuery: String = "",
    val streak: StreakBadge = StreakBadge(),
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
    val activePullOut: PullOutSelection? = null,
    val isDownloading: Boolean = false,
    val isSavingAdmin: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadError: String? = null,
    val showAdminAccountsSheet: Boolean = false,
    val adminAccounts: List<AdminAccountSummary> = emptyList(),
    val isLoadingAdminAccounts: Boolean = false,
    val adminAccountsStatus: String? = null,
    val pendingUploadUri: Uri? = null,
    val pendingUploadFileName: String = "",
    val pendingUploadSizeBytes: Long? = null,
    val isUploadingBook: Boolean = false,
    val uploadBookProgress: Float = 0f,
    val uploadBookError: String? = null
)

class BookshelfViewModel(
    private val userId: String,
    private val isAdmin: Boolean,
    private val repository: BookshelfRepository,
    private val streakManager: SilentStreakManager
) : ViewModel() {

    private val transient = MutableStateFlow(TransientState())

    val uiState: StateFlow<BookshelfUiState> = combine(
        repository.observeShelfBooks(userId),
        repository.observeSortMode(),
        streakManager.latestStreak,
        transient
    ) { books, sortMode, liveStreak, local ->
        val filtered = if (local.searchQuery.isBlank()) {
            books
        } else {
            val q = local.searchQuery.trim().lowercase()
            books.filter {
                it.title.lowercase().contains(q) ||
                    it.author.lowercase().contains(q) ||
                    it.genre.lowercase().contains(q) ||
                    it.seriesName?.lowercase()?.contains(q) == true
            }
        }

        val uniqueSagas = books
            .mapNotNull { it.seriesName?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .distinctBy { it.lowercase() }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

        BookshelfUiState(
            sections = buildShelfSections(filtered, sortMode),
            allBooksById = books.associateBy { it.id },
            existingSagas = uniqueSagas,
            sortMode = sortMode,
            searchQuery = local.searchQuery,
            streak = liveStreak ?: local.streak,
            isSyncing = local.isSyncing,
            syncMessage = local.syncMessage,
            activePullOut = local.activePullOut,
            isDownloading = local.isDownloading,
            isSavingAdmin = local.isSavingAdmin,
            downloadProgress = local.downloadProgress,
            downloadError = local.downloadError,
            showAdminAccountsSheet = local.showAdminAccountsSheet,
            adminAccounts = local.adminAccounts,
            isLoadingAdminAccounts = local.isLoadingAdminAccounts,
            adminAccountsStatus = local.adminAccountsStatus,
            pendingUploadUri = local.pendingUploadUri,
            pendingUploadFileName = local.pendingUploadFileName,
            pendingUploadSizeBytes = local.pendingUploadSizeBytes,
            isUploadingBook = local.isUploadingBook,
            uploadBookProgress = local.uploadBookProgress,
            uploadBookError = local.uploadBookError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BookshelfUiState(isSyncing = true)
    )

    init {
        initialSyncWithBackgroundDriveScan()
    }

    private fun initialSyncWithBackgroundDriveScan() {
        viewModelScope.launch {
            // 1. Fast initial load from Supabase so the shelf appears immediately
            transient.update { it.copy(isSyncing = true, syncMessage = null) }
            runCatching { streakManager.flushPendingChunks(userId) }
            repository.syncWithCloud(userId)
                .onSuccess { streak ->
                    streakManager.updateCachedStreak(streak)
                    transient.update {
                        it.copy(isSyncing = false, streak = streak, syncMessage = null)
                    }
                }
                .onFailure { err ->
                    transient.update {
                        it.copy(
                            isSyncing = false,
                            syncMessage = err.message ?: "Offline mode — showing cached library"
                        )
                    }
                    return@launch
                }

            // 2. Automatic silent Drive scan in background for newly uploaded or removed PDFs
            repository.syncDriveNow().onSuccess { summary ->
                if (summary.ingested > 0 || summary.movedSaga > 0 || summary.removed > 0) {
                    repository.syncWithCloud(userId).onSuccess { freshStreak ->
                        streakManager.updateCachedStreak(freshStreak)
                        transient.update { it.copy(streak = freshStreak) }
                    }
                }
            }
        }
    }

    fun refreshCatalog() {
        viewModelScope.launch {
            transient.update { it.copy(isSyncing = true, syncMessage = "Scanning Google Drive…") }
            runCatching { streakManager.flushPendingChunks(userId) }

            val driveResult = repository.syncDriveNow()
            val driveSummary = driveResult.getOrNull()

            repository.syncWithCloud(userId)
                .onSuccess { streak ->
                    streakManager.updateCachedStreak(streak)
                    val feedback = if (driveSummary == null) {
                        "Catalog synced (Drive scan unavailable: ${driveResult.exceptionOrNull()?.message ?: "redeploy download-book"})"
                    } else {
                        val changes = buildList {
                            if (driveSummary.ingested > 0) add("${driveSummary.ingested} added")
                            if (driveSummary.removed > 0) add("${driveSummary.removed} removed")
                            if (driveSummary.movedSaga > 0) add("${driveSummary.movedSaga} saga(s) updated")
                        }
                        if (changes.isEmpty()) {
                            "Library is up to date (${driveSummary.scanned} PDFs in Drive)"
                        } else {
                            "Synced Drive: ${changes.joinToString(", ")}"
                        }
                    }
                    transient.update {
                        it.copy(isSyncing = false, streak = streak, syncMessage = feedback)
                    }
                }
                .onFailure { err ->
                    transient.update {
                        it.copy(
                            isSyncing = false,
                            syncMessage = err.message ?: "Offline mode — showing cached library"
                        )
                    }
                }
        }
    }

    fun setSortMode(mode: ShelfSortMode) {
        viewModelScope.launch {
            repository.setSortMode(mode)
        }
    }

    fun onSearchQueryChange(query: String) {
        transient.update { it.copy(searchQuery = query) }
    }

    fun onSpineTap(book: ShelfBook) {
        transient.update {
            it.copy(
                activePullOut = PullOutSelection(bookId = book.id, forceDetailSheet = isAdmin),
                downloadProgress = 0f,
                downloadError = null
            )
        }
    }

    fun onSpineLongPress(book: ShelfBook) {
        transient.update {
            it.copy(
                activePullOut = PullOutSelection(bookId = book.id, forceDetailSheet = true),
                downloadProgress = 0f,
                downloadError = null
            )
        }
    }

    fun dismissPullOut() {
        if (transient.value.isDownloading) return
        transient.update {
            it.copy(activePullOut = null, downloadError = null, downloadProgress = 0f)
        }
    }

    fun startReturnFromReader(bookId: String) {
        transient.update {
            it.copy(
                activePullOut = PullOutSelection(
                    bookId = bookId,
                    forceDetailSheet = false,
                    isReturningFromReader = true
                ),
                downloadError = null,
                downloadProgress = 0f
            )
        }
    }

    fun downloadSelectedBook() {
        val currentBook = uiState.value.pulledOutBook ?: return
        if (transient.value.isDownloading) return

        viewModelScope.launch {
            transient.update {
                it.copy(isDownloading = true, downloadProgress = 0.02f, downloadError = null)
            }
            repository.downloadBook(currentBook) { progress ->
                transient.update { it.copy(downloadProgress = progress) }
            }.onSuccess {
                // Switch forceDetailSheet=false so the newly downloaded book swings open into reader
                transient.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = 1f,
                        activePullOut = PullOutSelection(bookId = currentBook.id, forceDetailSheet = false)
                    )
                }
            }.onFailure { err ->
                transient.update {
                    it.copy(
                        isDownloading = false,
                        downloadError = err.message ?: "Download failed"
                    )
                }
            }
        }
    }

    fun removeSelectedBookLocalCopy() {
        val currentBook = uiState.value.pulledOutBook ?: return
        viewModelScope.launch {
            repository.removeLocalCopy(currentBook.id)
            transient.update {
                it.copy(
                    activePullOut = PullOutSelection(bookId = currentBook.id, forceDetailSheet = true)
                )
            }
        }
    }

    fun saveAdminBookFullUpdate(draft: AdminBookMetadataDraft) {
        val currentBook = uiState.value.pulledOutBook ?: return
        if (transient.value.isSavingAdmin) return

        viewModelScope.launch {
            transient.update { it.copy(isSavingAdmin = true, downloadError = null) }
            repository.updateBookFullAsAdmin(
                bookId = currentBook.id,
                draft = draft
            ).onSuccess {
                transient.update { it.copy(isSavingAdmin = false, downloadError = null) }
            }.onFailure { err ->
                transient.update {
                    it.copy(
                        isSavingAdmin = false,
                        downloadError = err.message ?: "Failed to update book metadata"
                    )
                }
            }
        }
    }

    fun onAdminPdfPicked(uri: Uri, displayName: String, sizeBytes: Long?) {
        transient.update {
            it.copy(
                pendingUploadUri = uri,
                pendingUploadFileName = displayName,
                pendingUploadSizeBytes = sizeBytes,
                uploadBookProgress = 0f,
                uploadBookError = null
            )
        }
    }

    fun dismissAdminUploadDialog() {
        if (transient.value.isUploadingBook) return
        transient.update {
            it.copy(
                pendingUploadUri = null,
                pendingUploadFileName = "",
                pendingUploadSizeBytes = null,
                uploadBookProgress = 0f,
                uploadBookError = null
            )
        }
    }

    fun confirmAdminPdfUpload(draft: AdminBookMetadataDraft) {
        val uri = transient.value.pendingUploadUri ?: return
        if (transient.value.isUploadingBook) return

        val fileName = transient.value.pendingUploadFileName.ifBlank { "${draft.title}.pdf" }
        val fileSize = transient.value.pendingUploadSizeBytes

        viewModelScope.launch {
            transient.update {
                it.copy(isUploadingBook = true, uploadBookProgress = 0.01f, uploadBookError = null)
            }
            repository.uploadNewBookPdfAsAdmin(
                pdfUri = uri,
                rawFileName = fileName,
                fileSizeBytes = fileSize,
                draft = draft,
                onProgress = { progress ->
                    transient.update { it.copy(uploadBookProgress = progress) }
                }
            ).onSuccess {
                transient.update {
                    it.copy(
                        isUploadingBook = false,
                        pendingUploadUri = null,
                        pendingUploadFileName = "",
                        pendingUploadSizeBytes = null,
                        uploadBookProgress = 0f,
                        uploadBookError = null
                    )
                }
            }.onFailure { err ->
                transient.update {
                    it.copy(
                        isUploadingBook = false,
                        uploadBookError = err.message ?: "Failed to upload PDF"
                    )
                }
            }
        }
    }

    fun openAdminAccountsSheet() {
        transient.update { it.copy(showAdminAccountsSheet = true, adminAccountsStatus = null) }
        refreshAdminAccounts()
    }

    fun closeAdminAccountsSheet() {
        transient.update { it.copy(showAdminAccountsSheet = false, adminAccountsStatus = null) }
    }

    fun refreshAdminAccounts() {
        if (transient.value.isLoadingAdminAccounts) return
        viewModelScope.launch {
            transient.update { it.copy(isLoadingAdminAccounts = true, adminAccountsStatus = null) }
            repository.fetchAdminAccounts()
                .onSuccess { list ->
                    transient.update {
                        it.copy(
                            isLoadingAdminAccounts = false,
                            adminAccounts = list
                        )
                    }
                }
                .onFailure { err ->
                    transient.update {
                        it.copy(
                            isLoadingAdminAccounts = false,
                            adminAccountsStatus = err.message ?: "Failed to load accounts"
                        )
                    }
                }
        }
    }

    fun sendPasswordResetFromAdmin(email: String) {
        viewModelScope.launch {
            transient.update { it.copy(adminAccountsStatus = "Sending reset link to $email…") }
            repository.sendAdminPasswordReset(email)
                .onSuccess {
                    transient.update {
                        it.copy(adminAccountsStatus = "Reset link sent to $email.")
                    }
                }
                .onFailure { err ->
                    transient.update {
                        it.copy(adminAccountsStatus = err.message ?: "Failed to send reset link.")
                    }
                }
        }
    }

    private fun buildShelfSections(
        books: List<ShelfBook>,
        sortMode: ShelfSortMode
    ): List<ShelfSection> {
        if (books.isEmpty()) return emptyList()

        val sections = mutableListOf<ShelfSection>()

        // 1. Fixed top shelf: Reading Now (hidden in Admin catalog-management mode)
        if (!isAdmin) {
            val readingNow = books.filter {
                it.readingStatus == "reading" || (it.currentPage > 0 && it.readingStatus != "finished")
            }
            if (readingNow.isNotEmpty()) {
                sections += ShelfSection(
                    id = "reading_now",
                    title = "Reading Now",
                    books = readingNow,
                    isReadingNow = true
                )
            }
        }

        // 2. Main collection shelves sorted by user's choice
        when (sortMode) {
            ShelfSortMode.ALPHABETICAL -> {
                val sorted = books.sortedBy { it.title.lowercase() }
                val chunks = sorted.chunked(9)
                chunks.forEachIndexed { idx, shelfBooks ->
                    val firstChar = shelfBooks.first().title.firstOrNull()?.uppercaseChar() ?: '#'
                    val lastChar = shelfBooks.last().title.firstOrNull()?.uppercaseChar() ?: '#'
                    val label = if (chunks.size == 1) {
                        "Library Collection (A–Z)"
                    } else if (firstChar == lastChar) {
                        "Shelf $firstChar"
                    } else {
                        "Shelf $firstChar – $lastChar"
                    }
                    sections += ShelfSection(
                        id = "alpha_$idx",
                        title = label,
                        books = shelfBooks
                    )
                }
            }
            ShelfSortMode.GENRE -> {
                books
                    .groupBy { it.genre.ifBlank { "General" } }
                    .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                    .forEach { (genre, genreBooks) ->
                        sections += ShelfSection(
                            id = "genre_${genre.lowercase()}",
                            title = genre,
                            books = genreBooks.sortedBy { it.title.lowercase() }
                        )
                    }
            }
            ShelfSortMode.SAGA -> {
                val (inSaga, standalone) = books.partition { !it.seriesName.isNullOrBlank() }

                inSaga
                    .groupBy { it.seriesName!!.trim().lowercase() }
                    .values
                    .sortedBy { group -> group.first().seriesName!!.trim().lowercase() }
                    .forEach { sagaBooks ->
                        val displayTitle = sagaBooks.first().seriesName!!.trim()
                        val ordered = sagaBooks.sortedWith(
                            compareBy<ShelfBook> { it.seriesIndex ?: Double.MAX_VALUE }
                                .thenBy { it.publishedYear ?: Int.MAX_VALUE }
                                .thenBy { it.title.lowercase() }
                        )
                        sections += ShelfSection(
                            id = "saga_${displayTitle.lowercase()}",
                            title = displayTitle,
                            books = ordered
                        )
                    }

                if (standalone.isNotEmpty()) {
                    val sortedStandalone = standalone.sortedBy { it.title.lowercase() }
                    sortedStandalone.chunked(9).forEachIndexed { idx, chunk ->
                        val label = if (sortedStandalone.size <= 9) {
                            "Standalone Books"
                        } else {
                            "Standalone Books (${idx + 1})"
                        }
                        sections += ShelfSection(
                            id = "standalone_$idx",
                            title = label,
                            books = chunk
                        )
                    }
                }
            }
        }

        return sections
    }

    companion object {
        fun factory(
            userId: String,
            isAdmin: Boolean,
            repository: BookshelfRepository,
            streakManager: SilentStreakManager
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return BookshelfViewModel(userId, isAdmin, repository, streakManager) as T
                }
            }
    }
}
