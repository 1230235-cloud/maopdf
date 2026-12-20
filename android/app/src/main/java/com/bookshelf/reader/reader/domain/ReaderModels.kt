package com.bookshelf.reader.reader.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ReaderThemeMode(val displayName: String) {
    ORIGINAL("Original"),
    SEPIA("Sepia"),
    DARK("Dark")
}

enum class ReaderTransitionMode(val displayName: String) {
    PAGE_CURL("Book Curl"),
    CLEAN_SWIPE("Clean Swipe")
}

enum class HighlightToolMode {
    NONE,
    TEXT,
    FREEHAND
}

enum class HighlightPaletteColor(val hex: String, val label: String) {
    AMBER("#FFEB3B", "Amber"),
    MINT("#69F0AE", "Mint"),
    SKY("#40C4FF", "Sky"),
    CORAL("#FF80AB", "Coral")
}

@Serializable
data class NormalizedRect(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float
)

@Serializable
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

@Serializable
data class HighlightGeometry(
    val rects: List<NormalizedRect> = emptyList(),
    val points: List<NormalizedPoint> = emptyList(),
    @SerialName("stroke_width") val strokeWidth: Float = 0.022f
)

data class NormalizedWordBox(
    val text: String,
    val rect: NormalizedRect
)

data class BookBookmark(
    val id: String,
    val pageNumber: Int,
    val label: String?,
    val createdAtEpochMs: Long
)

data class PageHighlight(
    val id: String,
    val pageNumber: Int,
    val mode: String, // "text" | "freehand"
    val colorHex: String,
    val selectedText: String?,
    val geometry: HighlightGeometry,
    val createdAtEpochMs: Long
)
