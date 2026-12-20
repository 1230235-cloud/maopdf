package com.bookshelf.reader.bookshelf.presentation.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import coil.compose.AsyncImage
import com.bookshelf.reader.bookshelf.domain.AdminBookMetadataDraft
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.core.ui.theme.BrassAccent
import com.bookshelf.reader.core.ui.theme.ParchmentLight
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun BookPullOutOverlay(
    book: ShelfBook,
    forceDetailSheet: Boolean,
    isReturningFromReader: Boolean,
    isAdmin: Boolean,
    isSavingAdmin: Boolean,
    existingSagas: List<String>,
    isDownloading: Boolean,
    downloadProgress: Float,
    errorMessage: String?,
    onResolveBookCover: suspend (ShelfBook) -> File?,
    onDownloadClick: () -> Unit,
    onOpenReader: (ShelfBook) -> Unit,
    onRemoveLocalCopy: () -> Unit,
    onSaveAdminBookFull: (AdminBookMetadataDraft) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var showAdminSagaDialog by remember(book.id) { mutableStateOf(false) }
    var resolvedPdfCover by remember(book.id, book.localFilePath) { mutableStateOf<File?>(null) }

    LaunchedEffect(book.id, book.localFilePath) {
        resolvedPdfCover = onResolveBookCover(book)
    }
    val pullScale = remember(book.id, isReturningFromReader) {
        Animatable(if (isReturningFromReader) 1f else 0.48f)
    }
    val bookRotationY = remember(book.id, isReturningFromReader) {
        Animatable(if (isReturningFromReader) 0f else -80f)
    }
    val frontCoverSwingY = remember(book.id, isReturningFromReader) {
        Animatable(if (isReturningFromReader) -118f else 0f)
    }
    val openExpandProgress = remember(book.id, isReturningFromReader) {
        Animatable(if (isReturningFromReader) 1f else 0f)
    }
    var showMetadataSheet by remember(book.id, isReturningFromReader) { mutableStateOf(false) }
    var isClosingToShelf by remember(book.id, isReturningFromReader) { mutableStateOf(false) }

    suspend fun playOpenCoverAndNavigate(targetBook: ShelfBook) {
        showMetadataSheet = false
        kotlinx.coroutines.coroutineScope {
            launch {
                openExpandProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
                )
            }
            launch {
                frontCoverSwingY.animateTo(
                    targetValue = -118f,
                    animationSpec = tween(durationMillis = 440, easing = FastOutSlowInEasing)
                )
            }
        }
        onOpenReader(targetBook)
    }

    suspend fun playCloseAndReturnToShelf() {
        if (isClosingToShelf || isDownloading) return
        isClosingToShelf = true
        showMetadataSheet = false

        // 1. If the hardcover was open (returning from reader), close the cover and shrink from full screen
        if (frontCoverSwingY.value < -1f || openExpandProgress.value > 0.01f) {
            kotlinx.coroutines.coroutineScope {
                launch {
                    frontCoverSwingY.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
                    )
                }
                launch {
                    openExpandProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing)
                    )
                }
            }
        }

        // 2. Rotate back to vertical spine profile while sliding into the wooden shelf
        kotlinx.coroutines.coroutineScope {
            launch {
                pullScale.animateTo(
                    targetValue = 0.48f,
                    animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing)
                )
            }
            launch {
                bookRotationY.animateTo(
                    targetValue = -80f,
                    animationSpec = tween(durationMillis = 390, easing = FastOutSlowInEasing)
                )
            }
        }

        onDismiss()
    }

    fun triggerAnimatedDismiss() {
        if (!isClosingToShelf && !isDownloading) {
            scope.launch { playCloseAndReturnToShelf() }
        }
    }

    BackHandler(enabled = !isDownloading) {
        triggerAnimatedDismiss()
    }

    LaunchedEffect(book.id, forceDetailSheet, isReturningFromReader) {
        if (isReturningFromReader) {
            playCloseAndReturnToShelf()
            return@LaunchedEffect
        }

        // Step 1: Slide book forward out of the shelf slot
        launch {
            pullScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        // Step 2: Rotate from vertical spine profile to front-facing cover
        bookRotationY.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 430, easing = FastOutSlowInEasing)
        )

        // Step 3: Route according to role and local availability
        if (!isAdmin && book.isDownloaded && !forceDetailSheet) {
            playOpenCoverAndNavigate(book)
        } else {
            showMetadataSheet = true
        }
    }

    val baseColor = remember(book.spineStyle.baseColorHex) {
        parseHexColor(book.spineStyle.baseColorHex, Color(0xFF4A1C1C))
    }
    val foilColor = remember(book.spineStyle.foilColorHex) {
        parseHexColor(book.spineStyle.foilColorHex, Color(0xFFD4AF37))
    }

    val normalizedBackdrop = ((pullScale.value - 0.48f) / (1f - 0.48f)).coerceIn(0f, 1f)
    val expandT = openExpandProgress.value.coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = (0.80f + 0.20f * expandT) * normalizedBackdrop))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !isDownloading && !isClosingToShelf && expandT < 0.05f,
                onClick = ::triggerAnimatedDismiss
            )
            .padding(lerp(20.dp, 0.dp, expandT)),
        contentAlignment = Alignment.Center
    ) {
        val animatedBookWidth = lerp(176.dp, maxWidth, expandT)
        val animatedBookHeight = lerp(254.dp, maxHeight, expandT)
        val animatedEndCorner = lerp(8.dp, 0.dp, expandT)
        val animatedStartCorner = lerp(3.dp, 0.dp, expandT)
        val animatedPagePadV = lerp(4.dp, 0.dp, expandT)
        val animatedPagePadH = lerp(3.dp, 0.dp, expandT)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(lerp(18.dp, 0.dp, expandT))
        ) {
            // 3D Book Assembly (cream paper block + hinged hardcover front expanding to full screen)
            Box(
                modifier = Modifier
                    .width(animatedBookWidth)
                    .height(animatedBookHeight)
                    .graphicsLayer {
                        scaleX = pullScale.value
                        scaleY = pullScale.value
                        rotationY = bookRotationY.value
                        cameraDistance = 18f * density
                    }
                    .shadow(
                        elevation = lerp(22.dp, 0.dp, expandT),
                        shape = RoundedCornerShape(topEnd = animatedEndCorner, bottomEnd = animatedEndCorner)
                    )
            ) {
                // Underlying cream paper pages revealed as the cover swings open to full screen
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = animatedPagePadV, horizontal = animatedPagePadH)
                        .clip(RoundedCornerShape(topEnd = animatedEndCorner, bottomEnd = animatedEndCorner))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFFD9CEB8), ParchmentLight, Color(0xFFE8DEC8))
                            )
                        )
                )

                // Hinged hardcover front
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            rotationY = frontCoverSwingY.value
                            cameraDistance = 24f * density
                        }
                        .clip(
                            RoundedCornerShape(
                                topStart = animatedStartCorner,
                                bottomStart = animatedStartCorner,
                                topEnd = animatedEndCorner,
                                bottomEnd = animatedEndCorner
                            )
                        )
                        .background(baseColor)
                        .border(
                            width = lerp(1.5.dp, 0.dp, expandT),
                            color = foilColor.copy(alpha = 0.65f * (1f - expandT)),
                            shape = RoundedCornerShape(
                                topStart = animatedStartCorner,
                                bottomStart = animatedStartCorner,
                                topEnd = animatedEndCorner,
                                bottomEnd = animatedEndCorner
                            )
                        )
                ) {
                    val coverModel: Any? = resolvedPdfCover ?: book.coverUrl?.takeIf { it.isNotBlank() }
                    if (coverModel != null) {
                        AsyncImage(
                            model = coverModel,
                            contentDescription = "${book.title} cover",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        // Classic foil-stamped cloth/leather front cover when no external image URL exists
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = book.genre.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = foilColor.copy(alpha = 0.78f)
                            )
                            Text(
                                text = book.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = foilColor,
                                textAlign = TextAlign.Center,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = book.author,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Serif),
                                color = foilColor.copy(alpha = 0.88f),
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                        }
                    }

                    // Spine hinge crease shadow on the left edge of the front cover
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.Black.copy(alpha = 0.50f), Color.Transparent)
                                )
                            )
                    )
                }
            }

            // Enriched Book Metadata & Cloud Download / Local Actions Sheet
            if (expandT < 0.02f) {
                AnimatedVisibility(
                    visible = showMetadataSheet,
                    enter = fadeIn(tween(220)),
                    exit = fadeOut(tween(150))
                ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = book.title,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = FontFamily.Serif,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = book.author,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BrassAccent
                                )
                            }
                            IconButton(
                                onClick = ::triggerAnimatedDismiss,
                                enabled = !isDownloading && !isClosingToShelf,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close")
                            }
                        }

                        val metaParts = buildList {
                            if (!book.seriesName.isNullOrBlank()) {
                                val vol = book.formattedSeriesVolume?.let { " #$it" }.orEmpty()
                                add("${book.seriesName}$vol")
                            }
                            add(book.genre)
                            book.publishedYear?.let { add(it.toString()) }
                            book.pageCount?.let { add("$it pages") }
                            if (book.currentPage > 0) add("Page ${book.currentPage + 1}")
                        }
                        Text(
                            text = metaParts.joinToString(" • "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (!book.synopsis.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 120.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = book.synopsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                                )
                            }
                        }

                        errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        if (!isAdmin) {
                            if (isDownloading) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LinearProgressIndicator(
                                        progress = { downloadProgress },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = BrassAccent
                                    )
                                    Text(
                                        text = "Downloading PDF… ${(downloadProgress * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else if (!book.isDownloaded) {
                                Button(
                                    onClick = onDownloadClick,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Download & Open")
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            scope.launch { playOpenCoverAndNavigate(book) }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.MenuBook, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (book.currentPage > 0) {
                                                "Resume (p. ${book.currentPage + 1})"
                                            } else {
                                                "Read Book"
                                            }
                                        )
                                    }

                                    OutlinedButton(onClick = onRemoveLocalCopy) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Remove local file"
                                        )
                                    }
                                }
                            }
                        } else {
                            Button(
                                onClick = { showAdminSagaDialog = true },
                                enabled = !isSavingAdmin,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (isSavingAdmin) {
                                        "Saving Changes…"
                                    } else {
                                        "Edit All Book Details"
                                    }
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }

    if (showAdminSagaDialog && isAdmin) {
        AdminFullBookEditorDialog(
            dialogTitle = "Edit Book Information",
            initialBook = book,
            existingSagas = existingSagas,
            isBusy = isSavingAdmin,
            errorMessage = errorMessage,
            confirmLabel = "Save All Changes",
            onDismiss = { showAdminSagaDialog = false },
            onConfirm = { draft ->
                showAdminSagaDialog = false
                onSaveAdminBookFull(draft)
            }
        )
    }
}
