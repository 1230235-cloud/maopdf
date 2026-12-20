package com.bookshelf.reader.bookshelf.domain

import java.io.File
import kotlin.math.floor

enum class SpineTexture {
    LEATHER,
    LINEN,
    AGED_PAPER;

    companion object {
        fun fromRaw(raw: String): SpineTexture = when (raw.lowercase()) {
            "linen" -> LINEN
            "aged_paper" -> AGED_PAPER
            else -> LEATHER
        }
    }
}

data class SpineStyle(
    val texture: SpineTexture,
    val baseColorHex: String,
    val foilColorHex: String,
    val bandStyle: String,
    val heightRatio: Float
)

data class ShelfBook(
    val id: String,
    val title: String,
    val author: String,
    val synopsis: String?,
    val genre: String,
    val publishedYear: Int?,
    val pageCount: Int?,
    val coverUrl: String?,
    val fileSizeBytes: Long?,
    val spineStyle: SpineStyle,
    val seriesName: String?,
    val seriesIndex: Double?,
    val localFilePath: String?,
    val currentPage: Int,
    val readingStatus: String
) {
    val isDownloaded: Boolean
        get() = !localFilePath.isNullOrBlank() && File(localFilePath).exists()

    val formattedSeriesVolume: String?
        get() = seriesIndex?.let { idx ->
            if (floor(idx) == idx) {
                idx.toInt().toString()
            } else {
                idx.toString()
            }
        }
}

enum class ShelfSortMode {
    ALPHABETICAL,
    GENRE,
    SAGA
}

data class ShelfSection(
    val id: String,
    val title: String,
    val books: List<ShelfBook>,
    val isReadingNow: Boolean = false
)

data class StreakBadge(
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    val completedToday: Boolean = false
)

data class AdminAccountSummary(
    val userId: String,
    val email: String,
    val createdAt: String?,
    val lastSignInAt: String?,
    val emailConfirmed: Boolean,
    val currentStreak: Int,
    val longestStreak: Int,
    val booksReading: Int,
    val booksFinished: Int
)

data class AdminBookMetadataDraft(
    val title: String,
    val author: String,
    val synopsis: String?,
    val genre: String,
    val publishedYear: Int?,
    val pageCount: Int?,
    val coverUrl: String?,
    val seriesName: String?,
    val seriesIndex: Double?,
    val spineTexture: SpineTexture,
    val spineBaseColorHex: String,
    val spineFoilColorHex: String
)
