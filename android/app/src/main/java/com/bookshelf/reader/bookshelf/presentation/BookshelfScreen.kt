package com.bookshelf.reader.bookshelf.presentation

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SupervisorAccount
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.domain.ShelfSortMode
import com.bookshelf.reader.bookshelf.presentation.components.AdminAccountsSheet
import com.bookshelf.reader.bookshelf.presentation.components.AdminFullBookEditorDialog
import com.bookshelf.reader.bookshelf.presentation.components.BookPullOutOverlay
import com.bookshelf.reader.bookshelf.presentation.components.WoodenShelfRow
import com.bookshelf.reader.core.ui.theme.BrassAccent
import java.io.File

@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    isAdmin: Boolean,
    onResolveBookCover: suspend (ShelfBook) -> File?,
    onNavigateToReader: (ShelfBook) -> Unit,
    onSignOut: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            var displayName = "New Book.pdf"
            var fileSize: Long? = null
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        displayName = cursor.getString(nameIdx) ?: displayName
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        fileSize = cursor.getLong(sizeIdx)
                    }
                }
            }
            viewModel.onAdminPdfPicked(uri, displayName, fileSize)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top Library Header + Streak Counter
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "maopdf",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!isAdmin) {
                        // Streak pill (threshold rule remains strictly server-internal)
                        Surface(
                            color = if (state.streak.completedToday) {
                                BrassAccent.copy(alpha = 0.24f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(50)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocalFireDepartment,
                                    contentDescription = "Reading streak",
                                    tint = if (state.streak.currentStreak > 0) {
                                        Color(0xFFFF8F00)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "${state.streak.currentStreak}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    } else {
                        Surface(
                            color = BrassAccent.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "ADMIN",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = BrassAccent
                            )
                        }

                        IconButton(
                            onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) }
                        ) {
                            Icon(
                                imageVector = Icons.Default.UploadFile,
                                contentDescription = "Upload new book PDF",
                                tint = BrassAccent
                            )
                        }

                        IconButton(onClick = viewModel::openAdminAccountsSheet) {
                            Icon(
                                imageVector = Icons.Default.SupervisorAccount,
                                contentDescription = "Manage registered accounts",
                                tint = BrassAccent
                            )
                        }
                    }

                    IconButton(onClick = viewModel::refreshCatalog, enabled = !state.isSyncing) {
                        if (state.isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = BrassAccent
                            )
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Sync bookshelf")
                        }
                    }

                    IconButton(onClick = onSignOut) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out")
                    }
                }
            }

            // Search & Sort Mode Bar (Alphabetical vs Genre)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::onSearchQueryChange,
                    placeholder = { Text("Search title, author, or genre…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Arrange shelves:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilterChip(
                        selected = state.sortMode == ShelfSortMode.ALPHABETICAL,
                        onClick = { viewModel.setSortMode(ShelfSortMode.ALPHABETICAL) },
                        label = { Text("Alphabetical") }
                    )
                    FilterChip(
                        selected = state.sortMode == ShelfSortMode.GENRE,
                        onClick = { viewModel.setSortMode(ShelfSortMode.GENRE) },
                        label = { Text("By Genre") }
                    )
                    FilterChip(
                        selected = state.sortMode == ShelfSortMode.SAGA,
                        onClick = { viewModel.setSortMode(ShelfSortMode.SAGA) },
                        label = { Text("By Saga") }
                    )
                }

                state.syncMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Wooden Bookcase Shelves
            if (state.sections.isEmpty() && !state.isSyncing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Your shelves are empty. Upload a PDF to your Google Drive folder and tap Refresh.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = state.sections,
                        key = { it.id }
                    ) { section ->
                        WoodenShelfRow(
                            section = section,
                            pulledOutBookId = state.activePullOut?.bookId,
                            onBookTap = viewModel::onSpineTap,
                            onBookLongPress = viewModel::onSpineLongPress
                        )
                    }
                }
            }
        }

        // Interactive 3D Pull-Out & Open Book Overlay
        val activeSelection = state.activePullOut
        val pulledBook = state.pulledOutBook
        if (activeSelection != null && pulledBook != null) {
            BookPullOutOverlay(
                book = pulledBook,
                forceDetailSheet = activeSelection.forceDetailSheet,
                isReturningFromReader = activeSelection.isReturningFromReader,
                isAdmin = isAdmin,
                isSavingAdmin = state.isSavingAdmin,
                existingSagas = state.existingSagas,
                isDownloading = state.isDownloading,
                downloadProgress = state.downloadProgress,
                errorMessage = state.downloadError,
                onResolveBookCover = onResolveBookCover,
                onDownloadClick = viewModel::downloadSelectedBook,
                onOpenReader = { openedBook ->
                    viewModel.dismissPullOut()
                    onNavigateToReader(openedBook)
                },
                onRemoveLocalCopy = viewModel::removeSelectedBookLocalCopy,
                onSaveAdminBookFull = viewModel::saveAdminBookFullUpdate,
                onDismiss = viewModel::dismissPullOut
            )
        }

        if (isAdmin && state.showAdminAccountsSheet) {
            AdminAccountsSheet(
                accounts = state.adminAccounts,
                isLoading = state.isLoadingAdminAccounts,
                statusMessage = state.adminAccountsStatus,
                onRefresh = viewModel::refreshAdminAccounts,
                onSendPasswordReset = viewModel::sendPasswordResetFromAdmin,
                onDismiss = viewModel::closeAdminAccountsSheet
            )
        }

        if (isAdmin && state.pendingUploadUri != null) {
            val cleanBase = state.pendingUploadFileName
                .replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "")
                .replace("_", " ")
                .trim()
            val split = cleanBase.split(Regex("\\s+[-–—]\\s+"))
            val suggestedTitle = split.firstOrNull()?.trim().orEmpty()
            val suggestedAuthor = if (split.size >= 2) split.drop(1).joinToString(" - ").trim() else ""

            AdminFullBookEditorDialog(
                dialogTitle = "Upload New Book PDF",
                initialBook = null,
                initialSuggestedTitle = suggestedTitle,
                initialSuggestedAuthor = suggestedAuthor,
                existingSagas = state.existingSagas,
                isBusy = state.isUploadingBook,
                uploadProgress = state.uploadBookProgress,
                errorMessage = state.uploadBookError,
                confirmLabel = "Upload & Publish",
                onDismiss = viewModel::dismissAdminUploadDialog,
                onConfirm = viewModel::confirmAdminPdfUpload
            )
        }
    }
}
