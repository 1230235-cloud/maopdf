package com.bookshelf.reader.bookshelf.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bookshelf.reader.bookshelf.domain.ShelfBook
import com.bookshelf.reader.bookshelf.domain.ShelfSection
import com.bookshelf.reader.core.ui.theme.BrassAccent
import com.bookshelf.reader.core.ui.theme.WalnutPlankFront
import com.bookshelf.reader.core.ui.theme.WalnutPlankTop

@Composable
fun WoodenShelfRow(
    section: ShelfSection,
    pulledOutBookId: String?,
    onBookTap: (ShelfBook) -> Unit,
    onBookLongPress: (ShelfBook) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Engraved brass-accented shelf label
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (section.isReadingNow) {
                    BrassAccent.copy(alpha = 0.20f)
                } else {
                    Color(0xFF2E1E13)
                },
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = section.title,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (section.isReadingNow) BrassAccent else MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Recessed bookcase back wall + standing book spines
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(198.dp)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xFF0E0805),
                        0.35f to Color(0xFF1B110B),
                        1.0f to Color(0xFF24170F)
                    )
                ),
            contentAlignment = Alignment.BottomStart
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                section.books.forEach { book ->
                    RealisticBookSpine(
                        book = book,
                        isPulledOut = book.id == pulledOutBookId,
                        onTap = { onBookTap(book) },
                        onLongPress = { onBookLongPress(book) }
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
            }
        }

        // 3D Walnut Wooden Plank (top depth ledge + beveled front + cast shadow)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
        ) {
            val w = size.width
            val ledgeH = 7.dp.toPx()
            val frontH = 12.dp.toPx()
            val shadowH = size.height - ledgeH - frontH

            // Top surface where books rest
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF3A2313), WalnutPlankTop),
                    startY = 0f,
                    endY = ledgeH
                ),
                topLeft = Offset.Zero,
                size = Size(w, ledgeH)
            )

            // Crisp bevel highlight along front lip
            drawLine(
                color = Color(0xFF8B5E3C).copy(alpha = 0.65f),
                start = Offset(0f, ledgeH),
                end = Offset(w, ledgeH),
                strokeWidth = 1.2.dp.toPx()
            )

            // Front face of the wooden shelf
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(WalnutPlankFront, Color(0xFF28170B)),
                    startY = ledgeH,
                    endY = ledgeH + frontH
                ),
                topLeft = Offset(0f, ledgeH),
                size = Size(w, frontH)
            )

            // Subtle horizontal wood grain streaks
            val grainY1 = ledgeH + frontH * 0.38f
            val grainY2 = ledgeH + frontH * 0.72f
            drawLine(
                color = Color.Black.copy(alpha = 0.18f),
                start = Offset(0f, grainY1),
                end = Offset(w, grainY1),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = Color.White.copy(alpha = 0.05f),
                start = Offset(0f, grainY2),
                end = Offset(w, grainY2),
                strokeWidth = 1.dp.toPx()
            )

            // Drop shadow below shelf plank
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent),
                    startY = ledgeH + frontH,
                    endY = ledgeH + frontH + shadowH
                ),
                topLeft = Offset(0f, ledgeH + frontH),
                size = Size(w, shadowH)
            )
        }
    }
}
