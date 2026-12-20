package com.bookshelf.reader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bookshelf.reader.auth.presentation.AuthScreen
import com.bookshelf.reader.auth.presentation.SetNewPasswordDialog
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.presentation.BookshelfScreen
import com.bookshelf.reader.bookshelf.presentation.BookshelfViewModel
import com.bookshelf.reader.core.config.AppConfig
import com.bookshelf.reader.core.ui.theme.BookshelfTheme
import com.bookshelf.reader.reader.presentation.ReaderScreen
import com.bookshelf.reader.reader.presentation.ReaderViewModel
import com.bookshelf.reader.sync.LibrarySyncScheduler
import com.bookshelf.reader.updates.AppUpdateDialog
import com.bookshelf.reader.updates.AvailableAppUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val pendingRecoveryUri = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureRecoveryIntent(intent)

        val container = (application as BookshelfApplication).container
        LibrarySyncScheduler.enqueueWhenConnected(this)

        setContent {
            BookshelfTheme {
                val scope = rememberCoroutineScope()
                val session by container.authRepository.sessionFlow.collectAsStateWithLifecycle(initialValue = null)
                val incomingUri by pendingRecoveryUri.collectAsStateWithLifecycle()
                var activeReaderBook by remember { mutableStateOf<ShelfBook?>(null) }
                var showSetNewPasswordDialog by remember { mutableStateOf(false) }
                var availableUpdate by remember { mutableStateOf<AvailableAppUpdate?>(null) }

                LaunchedEffect(incomingUri) {
                    val raw = incomingUri ?: return@LaunchedEffect
                    pendingRecoveryUri.value = null
                    container.authRepository.consumeRecoveryDeepLink(raw)
                        .onSuccess { matched ->
                            if (matched) {
                                showSetNewPasswordDialog = true
                            }
                        }
                }

                val currentSession = session
                if (currentSession == null) {
                    activeReaderBook = null
                    availableUpdate = null
                    AuthScreen(authRepository = container.authRepository)
                } else {
                    LaunchedEffect(currentSession.userId) {
                        availableUpdate = container.appUpdateManager.checkForAvailableUpdate()
                    }

                    val isAdmin = AppConfig.isAdminEmail(currentSession.email)

                    val shelfViewModel: BookshelfViewModel = viewModel(
                        key = "shelf_${currentSession.userId}_$isAdmin",
                        factory = BookshelfViewModel.factory(
                            userId = currentSession.userId,
                            isAdmin = isAdmin,
                            repository = container.bookshelfRepository,
                            streakManager = container.streakManager
                        )
                    )

                    val currentBook = if (isAdmin) null else activeReaderBook
                    val localPath = currentBook?.localFilePath

                    if (!isAdmin && currentBook != null && !localPath.isNullOrBlank()) {
                        val readerViewModel: ReaderViewModel = viewModel(
                            key = "reader_${currentSession.userId}_${currentBook.id}",
                            factory = ReaderViewModel.factory(
                                userId = currentSession.userId,
                                bookId = currentBook.id,
                                initialPage = currentBook.currentPage,
                                readerRepository = container.readerRepository,
                                bookshelfRepository = container.bookshelfRepository,
                                streakManager = container.streakManager
                            )
                        )

                        val closeReaderToShelf = {
                            readerViewModel.flushRemainingActiveSeconds()
                            shelfViewModel.startReturnFromReader(currentBook.id)
                            activeReaderBook = null
                        }

                        BackHandler(onBack = closeReaderToShelf)

                        ReaderScreen(
                            bookTitle = currentBook.title,
                            localPdfPath = localPath,
                            viewModel = readerViewModel,
                            onBack = closeReaderToShelf
                        )
                    } else {
                        BookshelfScreen(
                            viewModel = shelfViewModel,
                            isAdmin = isAdmin,
                            onResolveBookCover = { book ->
                                container.pdfCoverCacheManager.resolveCoverFile(book)
                            },
                            onNavigateToReader = { opened ->
                                if (!isAdmin) {
                                    activeReaderBook = opened
                                }
                            },
                            onSignOut = {
                                scope.launch { container.authRepository.signOut() }
                            }
                        )
                    }
                }

                if (showSetNewPasswordDialog && session != null) {
                    SetNewPasswordDialog(
                        authRepository = container.authRepository,
                        onComplete = { showSetNewPasswordDialog = false }
                    )
                }

                val pendingUpdate = availableUpdate
                if (pendingUpdate != null && session != null && activeReaderBook == null) {
                    AppUpdateDialog(
                        update = pendingUpdate,
                        updateManager = container.appUpdateManager,
                        onDismiss = { availableUpdate = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureRecoveryIntent(intent)
    }

    private fun captureRecoveryIntent(intent: Intent?) {
        val dataString = intent?.dataString ?: return
        if (dataString.startsWith("maopdf://reset-password", ignoreCase = true)) {
            pendingRecoveryUri.value = dataString
        }
    }
}
