package com.bookshelf.reader.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ReaderDao {
    // --- Bookmarks ---
    @Query(
        """
        SELECT * FROM bookmarks
        WHERE userId = :userId AND bookId = :bookId AND pendingSyncAction != 'DELETE'
        ORDER BY pageNumber ASC
        """
    )
    fun observeBookmarks(userId: String, bookId: String): Flow<List<BookmarkEntity>>

    @Query(
        """
        SELECT * FROM bookmarks
        WHERE userId = :userId AND bookId = :bookId AND pageNumber = :pageNumber
        LIMIT 1
        """
    )
    suspend fun findBookmarkOnPage(userId: String, bookId: String, pageNumber: Int): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE id = :id LIMIT 1")
    suspend fun findBookmarkById(id: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE userId = :userId AND pendingSyncAction != 'NONE'")
    suspend fun getPendingBookmarks(userId: String): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookmark(bookmark: BookmarkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun hardDeleteBookmark(id: String)

    @Transaction
    suspend fun replaceCleanBookmarksForBook(
        userId: String,
        bookId: String,
        remoteItems: List<BookmarkEntity>
    ) {
        val pendingIds = getPendingBookmarks(userId).map { it.id }.toSet()
        deleteSyncedBookmarksForBook(userId, bookId)
        val filtered = remoteItems.filter { it.id !in pendingIds }
        upsertBookmarks(filtered)
    }

    @Query(
        """
        DELETE FROM bookmarks
        WHERE userId = :userId AND bookId = :bookId AND pendingSyncAction = 'NONE'
        """
    )
    suspend fun deleteSyncedBookmarksForBook(userId: String, bookId: String)

    // --- Highlights ---
    @Query(
        """
        SELECT * FROM highlights
        WHERE userId = :userId AND bookId = :bookId AND pendingSyncAction != 'DELETE'
        ORDER BY pageNumber ASC, createdAtEpochMs ASC
        """
    )
    fun observeHighlights(userId: String, bookId: String): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM highlights WHERE id = :id LIMIT 1")
    suspend fun findHighlightById(id: String): HighlightEntity?

    @Query("SELECT * FROM highlights WHERE userId = :userId AND pendingSyncAction != 'NONE'")
    suspend fun getPendingHighlights(userId: String): List<HighlightEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHighlight(highlight: HighlightEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHighlights(highlights: List<HighlightEntity>)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun hardDeleteHighlight(id: String)

    @Transaction
    suspend fun replaceCleanHighlightsForBook(
        userId: String,
        bookId: String,
        remoteItems: List<HighlightEntity>
    ) {
        val pendingIds = getPendingHighlights(userId).map { it.id }.toSet()
        deleteSyncedHighlightsForBook(userId, bookId)
        val filtered = remoteItems.filter { it.id !in pendingIds }
        upsertHighlights(filtered)
    }

    @Query(
        """
        DELETE FROM highlights
        WHERE userId = :userId AND bookId = :bookId AND pendingSyncAction = 'NONE'
        """
    )
    suspend fun deleteSyncedHighlightsForBook(userId: String, bookId: String)

    // --- Silent Streak Pending Activity Chunks ---
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertActivityChunk(chunk: PendingActivityChunkEntity)

    @Query(
        """
        SELECT * FROM pending_activity_chunks
        WHERE userId = :userId
        ORDER BY createdAtEpochMs ASC
        """
    )
    suspend fun getPendingActivityChunks(userId: String): List<PendingActivityChunkEntity>

    @Query("DELETE FROM pending_activity_chunks WHERE chunkId = :chunkId")
    suspend fun deleteActivityChunk(chunkId: String)
}
