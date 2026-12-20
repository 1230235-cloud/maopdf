package com.bookshelf.reader.reader.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bookshelf.reader.auth.domain.AuthRepository
import com.bookshelf.reader.core.database.BookDao
import com.bookshelf.reader.core.database.BookmarkEntity
import com.bookshelf.reader.core.database.HighlightEntity
import com.bookshelf.reader.core.database.ReaderDao
import com.bookshelf.reader.core.network.RemoteBookmarkDto
import com.bookshelf.reader.core.network.RemoteHighlightDto
import com.bookshelf.reader.core.network.SupabaseHttpClient
import com.bookshelf.reader.reader.domain.BookBookmark
import com.bookshelf.reader.reader.domain.HighlightGeometry
import com.bookshelf.reader.reader.domain.PageHighlight
import com.bookshelf.reader.reader.domain.ReaderRepository
import com.bookshelf.reader.reader.domain.ReaderThemeMode
import com.bookshelf.reader.reader.domain.ReaderTransitionMode
import com.bookshelf.reader.sync.LibrarySyncScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.time.OffsetDateTime
import java.util.UUID

private val Context.readerPrefs by preferencesDataStore(name = "reader_preferences")

class OfflineFirstReaderRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val readerDao: ReaderDao,
    private val authRepository: AuthRepository,
    private val api: SupabaseHttpClient
) : ReaderRepository {

    private val keyTheme = stringPreferencesKey("reader_theme_mode")
    private val keyTransition = stringPreferencesKey("reader_transition_mode")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun observeThemeMode(): Flow<ReaderThemeMode> =
        context.readerPrefs.data.map { prefs ->
            runCatching {
                ReaderThemeMode.valueOf(prefs[keyTheme] ?: ReaderThemeMode.ORIGINAL.name)
            }.getOrDefault(ReaderThemeMode.ORIGINAL)
        }

    override fun observeTransitionMode(): Flow<ReaderTransitionMode> =
        context.readerPrefs.data.map { prefs ->
            runCatching {
                ReaderTransitionMode.valueOf(prefs[keyTransition] ?: ReaderTransitionMode.PAGE_CURL.name)
            }.getOrDefault(ReaderTransitionMode.PAGE_CURL)
        }

    override suspend fun setThemeMode(mode: ReaderThemeMode) {
        context.readerPrefs.edit { it[keyTheme] = mode.name }
    }

    override suspend fun setTransitionMode(mode: ReaderTransitionMode) {
        context.readerPrefs.edit { it[keyTransition] = mode.name }
    }

    override fun observeBookmarks(userId: String, bookId: String): Flow<List<BookBookmark>> =
        readerDao.observeBookmarks(userId, bookId).map { entities ->
            entities.map { entity ->
                BookBookmark(
                    id = entity.id,
                    pageNumber = entity.pageNumber,
                    label = entity.label,
                    createdAtEpochMs = entity.createdAtEpochMs
                )
            }
        }

    override fun observeHighlights(userId: String, bookId: String): Flow<List<PageHighlight>> =
        readerDao.observeHighlights(userId, bookId).map { entities ->
            entities.map { entity ->
                val geom = runCatching {
                    json.decodeFromString<HighlightGeometry>(entity.geometryJson)
                }.getOrDefault(HighlightGeometry())

                PageHighlight(
                    id = entity.id,
                    pageNumber = entity.pageNumber,
                    mode = entity.mode,
                    colorHex = entity.colorHex,
                    selectedText = entity.selectedText,
                    geometry = geom,
                    createdAtEpochMs = entity.createdAtEpochMs
                )
            }
        }

    override suspend fun toggleBookmark(userId: String, bookId: String, pageNumber: Int) {
        val existing = readerDao.findBookmarkOnPage(userId, bookId, pageNumber)
        if (existing != null && existing.pendingSyncAction != "DELETE") {
            deleteBookmark(userId, existing.id)
        } else {
            val id = existing?.id ?: UUID.randomUUID().toString()
            val entity = BookmarkEntity(
                id = id,
                userId = userId,
                bookId = bookId,
                pageNumber = pageNumber,
                label = "Page ${pageNumber + 1}",
                createdAtEpochMs = System.currentTimeMillis(),
                pendingSyncAction = "UPSERT"
            )
            readerDao.upsertBookmark(entity)
            tryFlushOrSchedule(userId)
        }
    }

    override suspend fun deleteBookmark(userId: String, bookmarkId: String) {
        val existing = readerDao.findBookmarkById(bookmarkId) ?: return
        if (existing.pendingSyncAction == "UPSERT") {
            readerDao.hardDeleteBookmark(bookmarkId)
            return
        }

        readerDao.upsertBookmark(existing.copy(pendingSyncAction = "DELETE"))
        tryFlushOrSchedule(userId)
    }

    override suspend fun addHighlight(
        userId: String,
        bookId: String,
        pageNumber: Int,
        mode: String,
        colorHex: String,
        selectedText: String?,
        geometry: HighlightGeometry
    ) {
        val geomJson = json.encodeToString(HighlightGeometry.serializer(), geometry)
        val entity = HighlightEntity(
            id = UUID.randomUUID().toString(),
            userId = userId,
            bookId = bookId,
            pageNumber = pageNumber,
            mode = mode,
            colorHex = colorHex,
            selectedText = selectedText?.takeIf { it.isNotBlank() },
            geometryJson = geomJson,
            note = null,
            createdAtEpochMs = System.currentTimeMillis(),
            pendingSyncAction = "UPSERT"
        )
        readerDao.upsertHighlight(entity)
        tryFlushOrSchedule(userId)
    }

    override suspend fun deleteHighlight(userId: String, highlightId: String) {
        val existing = readerDao.findHighlightById(highlightId) ?: return
        if (existing.pendingSyncAction == "UPSERT") {
            readerDao.hardDeleteHighlight(highlightId)
            return
        }

        readerDao.upsertHighlight(existing.copy(pendingSyncAction = "DELETE"))
        tryFlushOrSchedule(userId)
    }

    override suspend fun syncBookAnnotations(userId: String, bookId: String) {
        flushAllPendingAnnotations(userId)

        val token = authRepository.getValidAccessToken() ?: return
        runCatching {
            val remoteBookmarks = api.fetchBookmarks(token, bookId).map { dto ->
                BookmarkEntity(
                    id = dto.id,
                    userId = dto.userId,
                    bookId = dto.bookId,
                    pageNumber = dto.pageNumber,
                    label = dto.label,
                    createdAtEpochMs = parseIsoMs(dto.createdAt),
                    pendingSyncAction = "NONE"
                )
            }
            readerDao.replaceCleanBookmarksForBook(userId, bookId, remoteBookmarks)

            val remoteHighlights = api.fetchHighlights(token, bookId).map { dto ->
                HighlightEntity(
                    id = dto.id,
                    userId = dto.userId,
                    bookId = dto.bookId,
                    pageNumber = dto.pageNumber,
                    mode = dto.mode,
                    colorHex = dto.colorHex,
                    selectedText = dto.selectedText,
                    geometryJson = dto.geometry.toString(),
                    note = dto.note,
                    createdAtEpochMs = parseIsoMs(dto.createdAt),
                    pendingSyncAction = "NONE"
                )
            }
            readerDao.replaceCleanHighlightsForBook(userId, bookId, remoteHighlights)
        }
    }

    override suspend fun flushAllPendingAnnotations(userId: String) {
        val token = authRepository.getValidAccessToken() ?: return

        // 1. Flush pending bookmarks
        val pendingBookmarks = readerDao.getPendingBookmarks(userId)
        for (bm in pendingBookmarks) {
            runCatching {
                when (bm.pendingSyncAction) {
                    "UPSERT" -> {
                        api.upsertBookmarks(
                            token,
                            listOf(
                                RemoteBookmarkDto(
                                    id = bm.id,
                                    userId = bm.userId,
                                    bookId = bm.bookId,
                                    pageNumber = bm.pageNumber,
                                    label = bm.label
                                )
                            )
                        )
                        readerDao.upsertBookmark(bm.copy(pendingSyncAction = "NONE"))
                    }
                    "DELETE" -> {
                        api.deleteBookmark(token, bm.id)
                        readerDao.hardDeleteBookmark(bm.id)
                    }
                }
            }
        }

        // 2. Flush pending highlights
        val pendingHighlights = readerDao.getPendingHighlights(userId)
        for (hl in pendingHighlights) {
            runCatching {
                when (hl.pendingSyncAction) {
                    "UPSERT" -> {
                        val geomElement = json.parseToJsonElement(hl.geometryJson)
                        api.upsertHighlights(
                            token,
                            listOf(
                                RemoteHighlightDto(
                                    id = hl.id,
                                    userId = hl.userId,
                                    bookId = hl.bookId,
                                    pageNumber = hl.pageNumber,
                                    mode = hl.mode,
                                    colorHex = hl.colorHex,
                                    selectedText = hl.selectedText,
                                    geometry = geomElement,
                                    note = hl.note
                                )
                            )
                        )
                        readerDao.upsertHighlight(hl.copy(pendingSyncAction = "NONE"))
                    }
                    "DELETE" -> {
                        api.deleteHighlight(token, hl.id)
                        readerDao.hardDeleteHighlight(hl.id)
                    }
                }
            }
        }
    }

    override suspend fun backfillBookPageCount(bookId: String, pageCount: Int) {
        if (pageCount <= 0) return
        bookDao.backfillPageCountIfMissing(bookId, pageCount)
        runCatching {
            val token = authRepository.getValidAccessToken() ?: return@runCatching
            api.reportBookPageCount(token, bookId, pageCount)
        }
    }

    private suspend fun tryFlushOrSchedule(userId: String) {
        val succeeded = runCatching {
            flushAllPendingAnnotations(userId)
            val remaining =
                readerDao.getPendingBookmarks(userId).isNotEmpty() ||
                    readerDao.getPendingHighlights(userId).isNotEmpty()
            !remaining
        }.getOrDefault(false)

        if (!succeeded) {
            LibrarySyncScheduler.enqueueWhenConnected(context)
        }
    }

    private fun parseIsoMs(raw: String?): Long =
        raw?.let {
            runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
        } ?: System.currentTimeMillis()
}
