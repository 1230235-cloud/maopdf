package com.bookshelf.reader.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY title COLLATE NOCASE ASC")
    fun observeAllBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books")
    suspend fun getAllBooksSnapshot(): List<BookEntity>

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    suspend fun getBookById(bookId: String): BookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooks(books: List<BookEntity>)

    @Query("DELETE FROM books WHERE id IN (:bookIds)")
    suspend fun deleteBooksByIds(bookIds: List<String>)

    @Transaction
    suspend fun mergeRemoteCatalog(remoteBooks: List<BookEntity>): List<BookEntity> {
        val existingList = getAllBooksSnapshot()
        val existingById = existingList.associateBy { it.id }
        val remoteIds = remoteBooks.mapTo(HashSet()) { it.id }
        val removedBooks = existingList.filter { it.id !in remoteIds }

        if (removedBooks.isNotEmpty()) {
            deleteBooksByIds(removedBooks.map { it.id })
        }

        val merged = remoteBooks.map { incoming ->
            val currentLocalPath = existingById[incoming.id]?.localFilePath
            incoming.copy(localFilePath = currentLocalPath)
        }
        if (merged.isNotEmpty()) {
            insertBooks(merged)
        }
        return removedBooks
    }

    @Query("UPDATE books SET localFilePath = :localPath WHERE id = :bookId")
    suspend fun updateLocalFilePath(bookId: String, localPath: String?)

    @Query("UPDATE books SET pageCount = :pageCount WHERE id = :bookId AND (pageCount IS NULL OR pageCount <= 0)")
    suspend fun backfillPageCountIfMissing(bookId: String, pageCount: Int)

    @Query(
        """
        UPDATE books
        SET title = :title,
            author = :author,
            synopsis = :synopsis,
            genre = :genre,
            publishedYear = :publishedYear,
            pageCount = COALESCE(:pageCount, pageCount),
            coverUrl = :coverUrl,
            seriesName = :seriesName,
            seriesIndex = :seriesIndex,
            spineTexture = :spineTexture,
            spineBaseColorHex = :spineBaseColorHex,
            spineFoilColorHex = :spineFoilColorHex
        WHERE id = :bookId
        """
    )
    suspend fun updateBookFullFields(
        bookId: String,
        title: String,
        author: String,
        synopsis: String?,
        genre: String,
        publishedYear: Int?,
        pageCount: Int?,
        coverUrl: String?,
        seriesName: String?,
        seriesIndex: Double?,
        spineTexture: String,
        spineBaseColorHex: String,
        spineFoilColorHex: String
    )

    @Query("SELECT * FROM reading_progress WHERE userId = :userId")
    fun observeReadingProgress(userId: String): Flow<List<ReadingProgressEntity>>

    @Query("SELECT * FROM reading_progress WHERE userId = :userId AND dirtySync = 1")
    suspend fun getDirtyProgress(userId: String): List<ReadingProgressEntity>

    @Query("SELECT * FROM reading_progress WHERE userId = :userId AND bookId = :bookId LIMIT 1")
    suspend fun getProgressForBook(userId: String, bookId: String): ReadingProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(progress: ReadingProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgressList(items: List<ReadingProgressEntity>)

    @Transaction
    suspend fun mergeRemoteProgress(userId: String, remoteItems: List<ReadingProgressEntity>) {
        for (remote in remoteItems) {
            val local = getProgressForBook(userId, remote.bookId)
            if (local == null || (!local.dirtySync && remote.lastReadAtEpochMs >= local.lastReadAtEpochMs)) {
                upsertProgress(remote.copy(dirtySync = false))
            }
        }
    }
}
