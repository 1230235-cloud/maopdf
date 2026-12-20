package com.bookshelf.reader

import android.app.Application
import com.bookshelf.reader.auth.data.SupabaseAuthRepository
import com.bookshelf.reader.auth.domain.AuthRepository
import com.bookshelf.reader.bookshelf.data.OfflineFirstBookshelfRepository
import com.bookshelf.reader.bookshelf.data.PdfCoverCacheManager
import com.bookshelf.reader.bookshelf.domain.BookshelfRepository
import com.bookshelf.reader.core.database.AppDatabase
import com.bookshelf.reader.core.network.SupabaseHttpClient
import com.bookshelf.reader.reader.data.OfflineFirstReaderRepository
import com.bookshelf.reader.reader.domain.ReaderRepository
import com.bookshelf.reader.streak.data.SilentStreakManager
import com.bookshelf.reader.updates.AppUpdateManager
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class AppContainer(context: Application) {
    val httpClient = SupabaseHttpClient()
    val database = AppDatabase.getInstance(context)
    val authRepository: AuthRepository = SupabaseAuthRepository(context, httpClient)
    val bookshelfRepository: BookshelfRepository = OfflineFirstBookshelfRepository(
        context = context,
        bookDao = database.bookDao(),
        authRepository = authRepository,
        api = httpClient
    )
    val readerRepository: ReaderRepository = OfflineFirstReaderRepository(
        context = context,
        bookDao = database.bookDao(),
        readerDao = database.readerDao(),
        authRepository = authRepository,
        api = httpClient
    )
    val streakManager = SilentStreakManager(
        context = context,
        readerDao = database.readerDao(),
        authRepository = authRepository,
        api = httpClient
    )
    val appUpdateManager = AppUpdateManager(
        context = context,
        api = httpClient
    )
    val pdfCoverCacheManager = PdfCoverCacheManager(
        context = context,
        authRepository = authRepository,
        api = httpClient
    )
}

class BookshelfApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
        container = AppContainer(this)
    }
}
