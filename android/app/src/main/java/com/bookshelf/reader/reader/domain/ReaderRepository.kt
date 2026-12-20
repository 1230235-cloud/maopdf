package com.bookshelf.reader.reader.domain

import kotlinx.coroutines.flow.Flow

interface ReaderRepository {
    fun observeThemeMode(): Flow<ReaderThemeMode>
    fun observeTransitionMode(): Flow<ReaderTransitionMode>
    suspend fun setThemeMode(mode: ReaderThemeMode)
    suspend fun setTransitionMode(mode: ReaderTransitionMode)

    fun observeBookmarks(userId: String, bookId: String): Flow<List<BookBookmark>>
    fun observeHighlights(userId: String, bookId: String): Flow<List<PageHighlight>>

    suspend fun toggleBookmark(userId: String, bookId: String, pageNumber: Int)
    suspend fun deleteBookmark(userId: String, bookmarkId: String)

    suspend fun addHighlight(
        userId: String,
        bookId: String,
        pageNumber: Int,
        mode: String,
        colorHex: String,
        selectedText: String?,
        geometry: HighlightGeometry
    )

    suspend fun deleteHighlight(userId: String, highlightId: String)
    suspend fun syncBookAnnotations(userId: String, bookId: String)
    suspend fun flushAllPendingAnnotations(userId: String)
    suspend fun backfillBookPageCount(bookId: String, pageCount: Int)
}
