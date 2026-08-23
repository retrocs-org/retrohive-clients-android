package org.retrocs.retrohive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The RetroHive wordmark: three bars and the name.
 *
 * Drawn rather than shipped as a PNG. Three rounded rectangles and a piece of
 * text cost nothing, scale to any size without a second asset, and take their
 * colour from the theme - so the same composable works in light and dark without
 * a second file and a rule for choosing between them.
 *
 * The three colours are the ones on the app icon, in the same order: the red,
 * green and blue of a scanline, which is what the icon is a picture of.
 */
@Composable
fun Wordmark(
    size: Dp = 34.dp,
    showsName: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val bars = listOf(
        Color(0xFFF3728C),
        Color(0xFF8CD9A6),
        Color(0xFF8CB8F3),
    )
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(size * 0.10f)) {
            bars.forEach { colour ->
                Box(
                    Modifier
                        .width(size * 0.16f)
                        .height(size)
                        .background(colour, RoundedCornerShape(size * 0.06f))
                )
            }
        }
        if (showsName) {
            Spacer(Modifier.width(size * 0.28f))
            Text(
                "RetroHive",
                fontSize = (size.value * 0.62f).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
