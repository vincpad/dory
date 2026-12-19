package io.github.vincpad.dory.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Dark only (the user's choice): colours of the app icon, electric blue fish
// on yellow, lightened where they sit on a dark background.
val ElectricBlue = Color(0xFF1F4BFF)
val Sun = Color(0xFFFFCC00)
val P1 = Color(0xFFF87171)
val P2 = Color(0xFFFB923C)
val P3 = Color(0xFF60A5FA)
val P4 = Color(0xFF8D9099)
val Overdue = Color(0xFFF87171)
val DueGreen = Color(0xFF4ADE80)

/** Window background, also used by the XML theme (res/values/colors.xml). */
val Night = Color(0xFF121317)

fun priorityColor(priority: Int) =
    when (priority) {
        1 -> P1
        2 -> P2
        3 -> P3
        else -> P4
    }

private val DoryDark =
    darkColorScheme(
        primary = Color(0xFF9DB1FF),
        onPrimary = Color(0xFF0A1A66),
        primaryContainer = Color(0xFF2A44C8),
        onPrimaryContainer = Color(0xFFDDE3FF),
        secondary = Sun,
        onSecondary = Color(0xFF3A2E00),
        secondaryContainer = Color(0xFF4D3F00),
        onSecondaryContainer = Color(0xFFFFE58A),
        background = Night,
        onBackground = Color(0xFFE6E6EA),
        surface = Night,
        onSurface = Color(0xFFE6E6EA),
        surfaceVariant = Color(0xFF2A2C33),
        onSurfaceVariant = Color(0xFFC3C6CF),
        surfaceContainer = Color(0xFF1C1D22),
        surfaceContainerHigh = Color(0xFF24262C),
        surfaceContainerHighest = Color(0xFF2E3037),
        outline = Color(0xFF8D9099),
        outlineVariant = Color(0xFF3D4048),
        error = Color(0xFFF87171),
    )

@Composable
fun DoryTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DoryDark, content = content)
}
