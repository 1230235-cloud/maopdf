package com.bookshelf.reader.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bookshelf.reader.BookshelfApplication
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class LibrarySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as BookshelfApplication).container
        val session = container.authRepository.sessionFlow.first() ?: return Result.success()
        val userId = session.userId

        return runCatching {
            container.readerRepository.flushAllPendingAnnotations(userId)
            container.streakManager.flushPendingChunks(userId)
            container.bookshelfRepository.syncWithCloud(userId).onSuccess { badge ->
                container.streakManager.updateCachedStreak(badge)
            }
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}

object LibrarySyncScheduler {
    private const val UNIQUE_WORK_NAME = "bookshelf_offline_sync"

    fun enqueueWhenConnected(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<LibrarySyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }
}
