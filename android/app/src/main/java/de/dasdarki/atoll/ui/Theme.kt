package de.dasdarki.atoll.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The colours of the desktop, `Theme` in its user interface. */
object AtollColors {
    val Background = Color(0xFF0B0C14)
    val Chrome = Color(0xFF10111B)
    val Surface = Color(0xFF171927)
    val SurfaceRaised = Color(0xFF1E2133)
    val Selected = Color(0x297C6CFF)
    val Border = Color(0x12FFFFFF)
    val Text = Color(0xFFE8EAF6)
    val TextMuted = Color(0xFF9BA1BF)
    val TextFaint = Color(0xFF646A88)
    val Accent = Color(0xFF7C6CFF)
    val AccentCyan = Color(0xFF22D3EE)
    val Danger = Color(0xFFFB7185)
}

/** The palette for island colours, the same order as on the desktop. */
val IslandColors = listOf(
    Color(0xFF8B5CF6),
    Color(0xFF3B82F6),
    Color(0xFF06B6D4),
    Color(0xFF14B8A6),
    Color(0xFF22C55E),
    Color(0xFFF59E0B),
    Color(0xFFF43F5E),
    Color(0xFF64748B),
)

fun islandColor(index: Int): Color = IslandColors[index.mod(IslandColors.size)]

@Composable
fun AtollTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AtollColors.Accent,
            onPrimary = Color.White,
            secondary = AtollColors.AccentCyan,
            background = AtollColors.Background,
            onBackground = AtollColors.Text,
            surface = AtollColors.Chrome,
            onSurface = AtollColors.Text,
            surfaceVariant = AtollColors.Surface,
            onSurfaceVariant = AtollColors.TextMuted,
            surfaceContainer = AtollColors.Surface,
            surfaceContainerHigh = AtollColors.SurfaceRaised,
            surfaceContainerHighest = AtollColors.SurfaceRaised,
            outline = AtollColors.TextFaint,
            outlineVariant = AtollColors.Border,
            error = AtollColors.Danger,
        ),
        content = content,
    )
}
