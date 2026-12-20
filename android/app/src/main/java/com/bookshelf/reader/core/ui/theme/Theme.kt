package com.bookshelf.reader.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val WalnutDark = Color(0xFF1A110B)
val WalnutSurface = Color(0xFF2B1C12)
val WalnutPlankTop = Color(0xFF5C3A21)
val WalnutPlankFront = Color(0xFF3E2514)
val BrassAccent = Color(0xFFD4AF37)
val ParchmentLight = Color(0xFFF4ECD8)
val ParchmentMuted = Color(0xFFC4B59B)

private val LibraryColorScheme = darkColorScheme(
    primary = BrassAccent,
    onPrimary = Color(0xFF1F1408),
    secondary = Color(0xFF8D6E63),
    onSecondary = ParchmentLight,
    background = WalnutDark,
    onBackground = ParchmentLight,
    surface = WalnutSurface,
    onSurface = ParchmentLight,
    surfaceVariant = Color(0xFF3A2619),
    onSurfaceVariant = ParchmentMuted
)

@Composable
fun BookshelfTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LibraryColorScheme,
        content = content
    )
}
