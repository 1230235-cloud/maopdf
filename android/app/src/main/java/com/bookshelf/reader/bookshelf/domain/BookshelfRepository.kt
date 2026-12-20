package com.bookshelf.reader.bookshelf.domain

import android.net.Uri
import kotlinx.coroutines.flow.Flow

interface BookshelfRepository {
    fun observeShelfBooks(userId: String): Flow<List<ShelfBook>>
    fun observeSortMode(): Flow<ShelfSortMode>
    suspend fun setSortMode(mode: ShelfSortMode)
    suspend fun syncWithCloud(userId: String): Result<StreakBadge>
    suspend fun syncDriveNow(): Result<DriveSyncSummary>
    suspend fun downloadBook(book: ShelfBook, onProgress: (Float) -> Unit): Result<FileResult>
    suspend fun removeLocalCopy(bookId: String)
    suspend fun updateReadingPosition(userId: String, bookId: String, currentPage: Int, totalPages: Int?)
    suspend fun updateBookFullAsAdmin(bookId: String, draft: AdminBookMetadataDraft): Result<Unit>
    suspend fun uploadNewBookPdfAsAdmin(
        pdfUri: Uri,
        rawFileName: String,
        fileSizeBytes: Long?,
        draft: AdminBookMetadataDraft,
        onProgress: (Float) -> Unit
    ): Result<Unit>
    suspend fun fetchAdminAccounts(): Result<List<AdminAccountSummary>>
    suspend fun sendAdminPasswordReset(email: String): Result<Unit>
}

data class FileResult(
    val localPath: String
)

data class DriveSyncSummary(
    val scanned: Int,
    val ingested: Int,
    val movedSaga: Int,
    val removed: Int
)
