package com.bookshelf.reader.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val driveFileId: String,
    val fileName: String,
    val title: String,
    val author: String,
    val synopsis: String?,
    val genre: String,
    val publishedYear: Int?,
    val pageCount: Int?,
    val coverUrl: String?,
    val fileSizeBytes: Long?,
    val spineTexture: String,
    val spineBaseColorHex: String,
    val spineFoilColorHex: String,
    val spineBandStyle: String,
    val spineHeightRatio: Float,
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val localFilePath: String? = null
)

@Entity(
    tableName = "reading_progress",
    primaryKeys = ["userId", "bookId"],
    indices = [Index(value = ["userId", "status", "lastReadAtEpochMs"])]
)
data class ReadingProgressEntity(
    val userId: String,
    val bookId: String,
    val currentPage: Int,
    val totalPages: Int?,
    val status: String, // "unread" | "reading" | "finished"
    val lastReadAtEpochMs: Long,
    val dirtySync: Boolean = false
)

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["userId", "bookId", "pageNumber"], unique = true)]
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val bookId: String,
    val pageNumber: Int,
    val label: String?,
    val createdAtEpochMs: Long,
    val pendingSyncAction: String = "NONE" // "NONE" | "UPSERT" | "DELETE"
)

@Entity(
    tableName = "highlights",
    indices = [Index(value = ["userId", "bookId", "pageNumber"])]
)
data class HighlightEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val bookId: String,
    val pageNumber: Int,
    val mode: String, // "text" | "freehand"
    val colorHex: String,
    val selectedText: String?,
    val geometryJson: String,
    val note: String?,
    val createdAtEpochMs: Long,
    val pendingSyncAction: String = "NONE" // "NONE" | "UPSERT" | "DELETE"
)

@Entity(
    tableName = "pending_activity_chunks",
    indices = [Index(value = ["userId", "localDateIso"])]
)
data class PendingActivityChunkEntity(
    @PrimaryKey val chunkId: String,
    val userId: String,
    val bookId: String,
    val localDateIso: String,
    val activeSeconds: Int,
    val createdAtEpochMs: Long
)
