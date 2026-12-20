package com.bookshelf.reader.bookshelf.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bookshelf.reader.auth.domain.AuthRepository
import com.bookshelf.reader.bookshelf.domain.AdminAccountSummary
import com.bookshelf.reader.bookshelf.domain.AdminBookMetadataDraft
import com.bookshelf.reader.bookshelf.domain.BookshelfRepository
import com.bookshelf.reader.bookshelf.domain.DriveSyncSummary
import com.bookshelf.reader.bookshelf.domain.FileResult
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.domain.ShelfSortMode
import com.bookshelf.reader.bookshelf.domain.SpineStyle
import com.bookshelf.reader.bookshelf.domain.SpineTexture
import com.bookshelf.reader.bookshelf.domain.StreakBadge
import com.bookshelf.reader.core.database.BookDao
import com.bookshelf.reader.core.database.BookEntity
import com.bookshelf.reader.core.database.ReadingProgressEntity
import com.bookshelf.reader.core.network.RemoteProgressDto
import com.bookshelf.reader.core.network.SupabaseHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

private val Context.shelfPrefs by preferencesDataStore(name = "bookshelf_preferences")

class OfflineFirstBookshelfRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val authRepository: AuthRepository,
    private val api: SupabaseHttpClient
) : BookshelfRepository {

    private val keySortMode = stringPreferencesKey("shelf_sort_mode")

    override fun observeShelfBooks(userId: String): Flow<List<ShelfBook>> =
        combine(
            bookDao.observeAllBooks(),
            bookDao.observeReadingProgress(userId)
        ) { books, progressList ->
            val progressByBookId = progressList.associateBy { it.bookId }
            books.map { entity ->
                val progress = progressByBookId[entity.id]
                val verifiedPath = entity.localFilePath?.takeIf { File(it).exists() }
                ShelfBook(
                    id = entity.id,
                    title = entity.title,
                    author = entity.author,
                    synopsis = entity.synopsis,
                    genre = entity.genre,
                    publishedYear = entity.publishedYear,
                    pageCount = entity.pageCount,
                    coverUrl = entity.coverUrl,
                    fileSizeBytes = entity.fileSizeBytes,
                    spineStyle = SpineStyle(
                        texture = SpineTexture.fromRaw(entity.spineTexture),
                        baseColorHex = entity.spineBaseColorHex,
                        foilColorHex = entity.spineFoilColorHex,
                        bandStyle = entity.spineBandStyle,
                        heightRatio = entity.spineHeightRatio
                    ),
                    seriesName = entity.seriesName,
                    seriesIndex = entity.seriesIndex,
                    localFilePath = verifiedPath,
                    currentPage = progress?.currentPage ?: 0,
                    readingStatus = progress?.status ?: "unread"
                )
            }
        }

    override fun observeSortMode(): Flow<ShelfSortMode> =
        context.shelfPrefs.data.map { prefs ->
            when (prefs[keySortMode]) {
                ShelfSortMode.GENRE.name -> ShelfSortMode.GENRE
                ShelfSortMode.SAGA.name -> ShelfSortMode.SAGA
                else -> ShelfSortMode.ALPHABETICAL
            }
        }

    override suspend fun setSortMode(mode: ShelfSortMode) {
        context.shelfPrefs.edit { prefs ->
            prefs[keySortMode] = mode.name
        }
    }

    override suspend fun syncDriveNow(): Result<DriveSyncSummary> = runCatching {
        val token = authRepository.getValidAccessToken()
            ?: throw IllegalStateException("Session expired. Please sign in again.")
        val res = api.triggerDriveSync(token)
        DriveSyncSummary(
            scanned = res.scanned,
            ingested = res.ingested,
            movedSaga = res.movedSaga,
            removed = res.removed
        )
    }

    override suspend fun syncWithCloud(userId: String): Result<StreakBadge> = runCatching {
        val token = authRepository.getValidAccessToken()
            ?: throw IllegalStateException("Session expired. Please sign in again.")

        // 1. Push any offline reading_progress changes first
        val dirtyProgress = bookDao.getDirtyProgress(userId)
        if (dirtyProgress.isNotEmpty()) {
            val outgoing = dirtyProgress.map { local ->
                RemoteProgressDto(
                    userId = local.userId,
                    bookId = local.bookId,
                    currentPage = local.currentPage,
                    totalPages = local.totalPages,
                    status = local.status,
                    lastReadAt = Instant.ofEpochMilli(local.lastReadAtEpochMs).toString()
                )
            }
            api.upsertReadingProgress(token, outgoing)
            bookDao.upsertProgressList(dirtyProgress.map { it.copy(dirtySync = false) })
        }

        // 2. Pull remote catalog and merge while preserving localFilePath
        val remoteBooks = api.fetchBooks(token).map { dto ->
            BookEntity(
                id = dto.id,
                driveFileId = dto.driveFileId,
                fileName = dto.fileName,
                title = dto.title,
                author = dto.author,
                synopsis = dto.synopsis,
                genre = dto.genre.ifBlank { "General" },
                publishedYear = dto.publishedYear,
                pageCount = dto.pageCount,
                coverUrl = dto.coverUrl,
                fileSizeBytes = dto.fileSizeBytes,
                spineTexture = dto.spineStyle.texture,
                spineBaseColorHex = dto.spineStyle.baseColorHex,
                spineFoilColorHex = dto.spineStyle.foilColorHex,
                spineBandStyle = dto.spineStyle.bandStyle,
                spineHeightRatio = dto.spineStyle.heightRatio.coerceIn(0.88f, 1.05f),
                seriesName = dto.seriesName,
                seriesIndex = dto.seriesIndex
            )
        }
        val removedBooks = bookDao.mergeRemoteCatalog(remoteBooks)
        removedBooks.forEach { removed ->
            removed.localFilePath?.let { path -> runCatching { File(path).delete() } }
            runCatching { File(context.cacheDir, "covers/${removed.id}.jpg").delete() }
        }

        // 3. Pull remote reading progress
        val remoteProgress = api.fetchReadingProgress(token).map { dto ->
            val epochMs = dto.lastReadAt?.let { raw ->
                runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            } ?: System.currentTimeMillis()

            ReadingProgressEntity(
                userId = dto.userId,
                bookId = dto.bookId,
                currentPage = dto.currentPage,
                totalPages = dto.totalPages,
                status = dto.status,
                lastReadAtEpochMs = epochMs,
                dirtySync = false
            )
        }
        bookDao.mergeRemoteProgress(userId, remoteProgress)

        // 4. Fetch visible streak summary (threshold stays server-internal)
        val streakDto = api.fetchUserStreak(token, LocalDate.now().toString())
        StreakBadge(
            currentStreak = streakDto.currentStreak,
            longestStreak = streakDto.longestStreak,
            completedToday = streakDto.completedToday
        )
    }

    override suspend fun downloadBook(
        book: ShelfBook,
        onProgress: (Float) -> Unit
    ): Result<FileResult> = runCatching {
        val token = authRepository.getValidAccessToken()
            ?: throw IllegalStateException("Session expired. Please sign in again.")

        val booksDir = File(context.filesDir, "books")
        val targetFile = File(booksDir, "${book.id}.pdf")

        api.downloadBookPdf(
            accessToken = token,
            bookId = book.id,
            expectedBytes = book.fileSizeBytes,
            destinationFile = targetFile,
            onProgress = onProgress
        )

        bookDao.updateLocalFilePath(book.id, targetFile.absolutePath)
        FileResult(localPath = targetFile.absolutePath)
    }

    override suspend fun removeLocalCopy(bookId: String) = withContext(Dispatchers.IO) {
        val entity = bookDao.getBookById(bookId)
        entity?.localFilePath?.let { path ->
            runCatching { File(path).delete() }
        }
        bookDao.updateLocalFilePath(bookId, null)
    }

    override suspend fun updateReadingPosition(
        userId: String,
        bookId: String,
        currentPage: Int,
        totalPages: Int?
    ) {
        val nowMs = System.currentTimeMillis()
        val computedStatus = when {
            totalPages != null && totalPages > 0 && currentPage >= totalPages - 1 -> "finished"
            else -> "reading"
        }

        val entity = ReadingProgressEntity(
            userId = userId,
            bookId = bookId,
            currentPage = currentPage.coerceAtLeast(0),
            totalPages = totalPages,
            status = computedStatus,
            lastReadAtEpochMs = nowMs,
            dirtySync = true
        )
        bookDao.upsertProgress(entity)

        // Best-effort immediate cloud push; falls back seamlessly to next sync if offline
        runCatching {
            val token = authRepository.getValidAccessToken() ?: return@runCatching
            api.upsertReadingProgress(
                token,
                listOf(
                    RemoteProgressDto(
                        userId = userId,
                        bookId = bookId,
                        currentPage = entity.currentPage,
                        totalPages = entity.totalPages,
                        status = entity.status,
                        lastReadAt = Instant.ofEpochMilli(nowMs).toString()
                    )
                )
            )
            bookDao.upsertProgress(entity.copy(dirtySync = false))
        }
    }

    override suspend fun updateBookFullAsAdmin(
        bookId: String,
        draft: AdminBookMetadataDraft
    ): Result<Unit> = runCatching {
        val token = authRepository.getValidAccessToken()
            ?: throw IllegalStateException("Session expired. Please sign in again.")

        val cleanTitle = draft.title.trim().ifEmpty {
            throw IllegalArgumentException("Book title cannot be empty.")
        }
        val cleanAuthor = draft.author.trim().ifEmpty { "Unknown Author" }
        val cleanSynopsis = draft.synopsis?.trim()?.takeIf { it.isNotEmpty() }
        val cleanGenre = draft.genre.trim().ifEmpty { "General" }
        val cleanCover = draft.coverUrl?.trim()?.takeIf { it.isNotEmpty() }
        val cleanSeries = draft.seriesName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanIndex = if (cleanSeries != null) draft.seriesIndex else null
        val textureRaw = draft.spineTexture.name.lowercase()

        api.adminUpdateBookFull(
            accessToken = token,
            bookId = bookId,
            title = cleanTitle,
            author = cleanAuthor,
            synopsis = cleanSynopsis,
            genre = cleanGenre,
            publishedYear = draft.publishedYear,
            pageCount = draft.pageCount,
            coverUrl = cleanCover,
            seriesName = cleanSeries,
            seriesIndex = cleanIndex,
            spineTexture = textureRaw,
            spineBaseColorHex = draft.spineBaseColorHex,
            spineFoilColorHex = draft.spineFoilColorHex
        )

        bookDao.updateBookFullFields(
            bookId = bookId,
            title = cleanTitle,
            author = cleanAuthor,
            synopsis = cleanSynopsis,
            genre = cleanGenre,
            publishedYear = draft.publishedYear,
            pageCount = draft.pageCount,
            coverUrl = cleanCover,
            seriesName = cleanSeries,
            seriesIndex = cleanIndex,
            spineTexture = textureRaw,
            spineBaseColorHex = draft.spineBaseColorHex,
            spineFoilColorHex = draft.spineFoilColorHex
        )
    }

    override suspend fun uploadNewBookPdfAsAdmin(
        pdfUri: Uri,
        rawFileName: String,
        fileSizeBytes: Long?,
        draft: AdminBookMetadataDraft,
        onProgress: (Float) -> Unit
    ): Result<Unit> = runCatching {
        val token = authRepository.getValidAccessToken()
            ?: throw IllegalStateException("Session expired. Please sign in again.")

        val cleanTitle = draft.title.trim().ifEmpty {
            throw IllegalArgumentException("Book title cannot be empty.")
        }
        val cleanAuthor = draft.author.trim().ifEmpty { "Unknown Author" }
        val cleanSeries = draft.seriesName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanIndex = if (cleanSeries != null) draft.seriesIndex else null
        val cleanGenre = draft.genre.trim().ifEmpty { "General" }
        val cleanSynopsis = draft.synopsis?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCover = draft.coverUrl?.trim()?.takeIf { it.isNotEmpty() }
        val textureRaw = draft.spineTexture.name.lowercase()

        val prefix = cleanIndex?.let { idx ->
            val num = if (kotlin.math.floor(idx) == idx) idx.toInt().toString() else idx.toString()
            "$num. "
        }.orEmpty()
        val formattedDriveName = "$prefix$cleanTitle - $cleanAuthor.pdf"

        onProgress(0.02f)
        val initDto = api.adminInitPdfUpload(
            accessToken = token,
            fileName = formattedDriveName,
            seriesName = cleanSeries
        )

        val driveFile = api.uploadPdfStreamToDrive(
            uploadUrl = initDto.uploadUrl,
            contentResolver = context.contentResolver,
            pdfUri = pdfUri,
            totalBytes = fileSizeBytes,
            onProgress = { p -> onProgress((0.05f + p * 0.88f).coerceIn(0.05f, 0.93f)) }
        )

        val finalSize = driveFile.size?.toLongOrNull() ?: fileSizeBytes
        val newBookId = api.adminRegisterUploadedBook(
            accessToken = token,
            driveFileId = driveFile.id,
            fileName = initDto.fileName,
            fileSizeBytes = finalSize,
            title = cleanTitle,
            author = cleanAuthor,
            synopsis = cleanSynopsis,
            genre = cleanGenre,
            publishedYear = draft.publishedYear,
            pageCount = draft.pageCount,
            coverUrl = cleanCover,
            seriesName = cleanSeries,
            seriesIndex = cleanIndex,
            spineTexture = textureRaw,
            spineBaseColorHex = draft.spineBaseColorHex,
            spineFoilColorHex = draft.spineFoilColorHex
        ).trim('"')

        bookDao.insertBooks(
            listOf(
                BookEntity(
                    id = newBookId,
                    driveFileId = driveFile.id,
                    fileName = initDto.fileName,
                    title = cleanTitle,
                    author = cleanAuthor,
                    synopsis = cleanSynopsis,
                    genre = cleanGenre,
                    publishedYear = draft.publishedYear,
                    pageCount = draft.pageCount,
                    coverUrl = cleanCover,
                    fileSizeBytes = finalSize,
                    spineTexture = textureRaw,
                    spineBaseColorHex = draft.spineBaseColorHex,
                    spineFoilColorHex = draft.spineFoilColorHex,
                    spineBandStyle = "classic_ribbed",
                    spineHeightRatio = 0.98f,
                    seriesName = cleanSeries,
                    seriesIndex = cleanIndex,
                    localFilePath = null
                )
            )
        )
        onProgress(1f)
    }

    override suspend fun fetchAdminAccounts(): Result<List<AdminAccountSummary>> = runCatching {
        val token = authRepository.getValidAccessToken()
            ?: throw IllegalStateException("Session expired. Please sign in again.")

        api.adminListAccounts(token).map { dto ->
            AdminAccountSummary(
                userId = dto.userId,
                email = dto.email,
                createdAt = dto.createdAt,
                lastSignInAt = dto.lastSignInAt,
                emailConfirmed = dto.emailConfirmed,
                currentStreak = dto.currentStreak,
                longestStreak = dto.longestStreak,
                booksReading = dto.booksReading,
                booksFinished = dto.booksFinished
            )
        }
    }

    override suspend fun sendAdminPasswordReset(email: String): Result<Unit> =
        authRepository.requestPasswordReset(email)
}
