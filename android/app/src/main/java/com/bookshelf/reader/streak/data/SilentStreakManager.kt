package com.bookshelf.reader.streak.data

import android.content.Context
import com.bookshelf.reader.auth.domain.AuthRepository
import com.bookshelf.reader.bookshelf.domain.StreakBadge
import com.bookshelf.reader.core.database.PendingActivityChunkEntity
import com.bookshelf.reader.core.database.ReaderDao
import com.bookshelf.reader.core.network.SupabaseHttpClient
import com.bookshelf.reader.sync.LibrarySyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import java.util.UUID

class SilentStreakManager(
    private val context: Context,
    private val readerDao: ReaderDao,
    private val authRepository: AuthRepository,
    private val api: SupabaseHttpClient
) {
    private val _latestStreak = MutableStateFlow<StreakBadge?>(null)
    val latestStreak: StateFlow<StreakBadge?> = _latestStreak.asStateFlow()

    fun updateCachedStreak(badge: StreakBadge) {
        _latestStreak.value = badge
    }

    /**
     * Persists an idempotent chunk of active reading seconds for today's local date
     * and attempts an immediate server sync (falling back to WorkManager if offline).
     */
    suspend fun recordActiveReadingChunk(
        userId: String,
        bookId: String,
        activeSeconds: Int
    ) {
        val clamped = activeSeconds.coerceIn(0, 3600)
        if (clamped < 5) return

        val chunk = PendingActivityChunkEntity(
            chunkId = UUID.randomUUID().toString(),
            userId = userId,
            bookId = bookId,
            localDateIso = LocalDate.now().toString(),
            activeSeconds = clamped,
            createdAtEpochMs = System.currentTimeMillis()
        )

        readerDao.insertActivityChunk(chunk)
        val allSynced = flushPendingChunks(userId)
        if (!allSynced) {
            LibrarySyncScheduler.enqueueWhenConnected(context)
        }
    }

    /**
     * Pushes all queued reading chunks idempotently to Supabase.
     * Returns true if the local queue is completely empty afterward.
     */
    suspend fun flushPendingChunks(userId: String): Boolean {
        val pending = readerDao.getPendingActivityChunks(userId)
        if (pending.isEmpty()) return true

        val token = authRepository.getValidAccessToken() ?: return false
        val todayIso = LocalDate.now().toString()

        for (chunk in pending) {
            val result = runCatching {
                api.recordReadingActivity(
                    accessToken = token,
                    chunkId = chunk.chunkId,
                    bookId = chunk.bookId,
                    localDateIso = chunk.localDateIso,
                    activeSeconds = chunk.activeSeconds,
                    clientTodayIso = todayIso
                )
            }

            val dto = result.getOrNull() ?: return false
            readerDao.deleteActivityChunk(chunk.chunkId)
            _latestStreak.value = StreakBadge(
                currentStreak = dto.currentStreak,
                longestStreak = dto.longestStreak,
                completedToday = dto.completedToday
            )
        }

        return readerDao.getPendingActivityChunks(userId).isEmpty()
    }
}
