package com.bookshelf.reader.bookshelf.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bookshelf.reader.bookshelf.domain.AdminBookMetadataDraft
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.domain.SpineTexture
import com.bookshelf.reader.core.ui.theme.BrassAccent

private val SPINE_COLOR_PRESETS = listOf(
    "#4A1C1C" to "#D4AF37",
    "#1B3B2B" to "#E5C158",
    "#1C2A44" to "#D8DEE9",
    "#3E2723" to "#E0C097",
    "#2F3E46" to "#F4F1DE",
    "#5C4033" to "#F2CC8F",
    "#3D405B" to "#F4F1DE",
    "#6B4F3A" to "#F5E6CA"
)

@Composable
fun AdminFullBookEditorDialog(
    dialogTitle: String,
    initialBook: ShelfBook?,
    initialSuggestedTitle: String = "",
    initialSuggestedAuthor: String = "",
    existingSagas: List<String>,
    isBusy: Boolean = false,
    uploadProgress: Float? = null,
    errorMessage: String? = null,
    confirmLabel: String = "Save Changes",
    onDismiss: () -> Unit,
    onConfirm: (AdminBookMetadataDraft) -> Unit
) {
    val key = initialBook?.id ?: initialSuggestedTitle
    var title by remember(key) { mutableStateOf(initialBook?.title ?: initialSuggestedTitle) }
    var author by remember(key) { mutableStateOf(initialBook?.author ?: initialSuggestedAuthor) }
    var synopsis by remember(key) { mutableStateOf(initialBook?.synopsis.orEmpty()) }
    var genre by remember(key) { mutableStateOf(initialBook?.genre ?: "General") }
    var yearText by remember(key) { mutableStateOf(initialBook?.publishedYear?.toString().orEmpty()) }
    var pagesText by remember(key) { mutableStateOf(initialBook?.pageCount?.toString().orEmpty()) }
    var coverUrl by remember(key) { mutableStateOf(initialBook?.coverUrl.orEmpty()) }
    var sagaName by remember(key) { mutableStateOf(initialBook?.seriesName.orEmpty()) }
    var volumeText by remember(key) { mutableStateOf(initialBook?.formattedSeriesVolume.orEmpty()) }
    var texture by remember(key) {
        mutableStateOf(initialBook?.spineStyle?.texture ?: SpineTexture.LEATHER)
    }
    var baseColorHex by remember(key) {
        mutableStateOf(initialBook?.spineStyle?.baseColorHex ?: "#4A1C1C")
    }
    var foilColorHex by remember(key) {
        mutableStateOf(initialBook?.spineStyle?.foilColorHex ?: "#D4AF37")
    }
    var validationError by remember(key) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Text(
                text = dialogTitle,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title *") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("Author") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = synopsis,
                    onValueChange = { synopsis = it },
                    label = { Text("Description / Synopsis") },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = genre,
                        onValueChange = { genre = it },
                        label = { Text("Genre") },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = yearText,
                        onValueChange = { yearText = it },
                        label = { Text("Year") },
                        singleLine = true,
                        enabled = !isBusy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.7f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pagesText,
                        onValueChange = { pagesText = it },
                        label = { Text("Pages") },
                        singleLine = true,
                        enabled = !isBusy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.7f)
                    )
                    OutlinedTextField(
                        value = coverUrl,
                        onValueChange = { coverUrl = it },
                        label = { Text("Cover Image URL") },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1.3f)
                    )
                }

                OutlinedTextField(
                    value = sagaName,
                    onValueChange = { sagaName = it },
                    label = { Text("Saga Name (empty = Standalone)") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                if (existingSagas.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        existingSagas.forEach { saga ->
                            AssistChip(
                                onClick = { if (!isBusy) sagaName = saga },
                                label = { Text(saga) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = volumeText,
                    onValueChange = { volumeText = it },
                    label = { Text("Volume / Order # (e.g. 1, 2, 1.5)") },
                    singleLine = true,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Spine Binding Texture & Color",
                    style = MaterialTheme.typography.labelMedium,
                    color = BrassAccent
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpineTexture.entries.forEach { opt ->
                        FilterChip(
                            selected = texture == opt,
                            onClick = { if (!isBusy) texture = opt },
                            label = {
                                Text(
                                    when (opt) {
                                        SpineTexture.LEATHER -> "Leather"
                                        SpineTexture.LINEN -> "Linen"
                                        SpineTexture.AGED_PAPER -> "Aged"
                                    }
                                )
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SPINE_COLOR_PRESETS.forEach { (baseHex, foilHex) ->
                        val swatch = remember(baseHex) { parseHexColor(baseHex, Color(0xFF4A1C1C)) }
                        val selected = baseColorHex.equals(baseHex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(if (selected) 30.dp else 24.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) BrassAccent else Color.White.copy(alpha = 0.4f),
                                    shape = CircleShape
                                )
                                .clickable(enabled = !isBusy) {
                                    baseColorHex = baseHex
                                    foilColorHex = foilHex
                                }
                        )
                    }
                }

                if (uploadProgress != null && isBusy) {
                    LinearProgressIndicator(
                        progress = { uploadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = BrassAccent
                    )
                    Text(
                        text = "Uploading PDF to Google Drive… ${(uploadProgress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                (validationError ?: errorMessage)?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isBusy,
                onClick = {
                    if (title.isBlank()) {
                        validationError = "Title is required."
                        return@Button
                    }
                    validationError = null
                    val cleanSeries = sagaName.trim().takeIf { it.isNotEmpty() }
                    onConfirm(
                        AdminBookMetadataDraft(
                            title = title.trim(),
                            author = author.trim().ifEmpty { "Unknown Author" },
                            synopsis = synopsis.trim().takeIf { it.isNotEmpty() },
                            genre = genre.trim().ifEmpty { "General" },
                            publishedYear = yearText.trim().toIntOrNull(),
                            pageCount = pagesText.trim().toIntOrNull(),
                            coverUrl = coverUrl.trim().takeIf { it.isNotEmpty() },
                            seriesName = cleanSeries,
                            seriesIndex = if (cleanSeries != null) {
                                volumeText.trim().replace(',', '.').toDoubleOrNull()
                            } else {
                                null
                            },
                            spineTexture = texture,
                            spineBaseColorHex = baseColorHex,
                            spineFoilColorHex = foilColorHex
                        )
                    )
                }
            ) {
                Text(if (isBusy) "Saving…" else confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) {
                Text("Cancel")
            }
        }
    )
}
