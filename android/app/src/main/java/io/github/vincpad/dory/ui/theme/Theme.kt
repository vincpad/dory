package io.github.vincpad.dory.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Colours of the app icon: electric blue fish on yellow.
val ElectricBlue = Color(0xFF1F4BFF)
val Sun = Color(0xFFFFCC00)
val P1 = Color(0xFFDC2626)
val P2 = Color(0xFFEA8A00)
val P3 = Color(0xFF2563EB)
val P4 = Color(0xFF9A9A9A)
val Overdue = Color(0xFFDC2626)
val DueGreen = Color(0xFF15803D)

fun priorityColor(priority: Int) =
    when (priority) {
        1 -> P1
        2 -> P2
        3 -> P3
        else -> P4
    }

@Composable
fun DoryTheme(content: @Composable () -> Unit) {
    val colors =
        if (isSystemInDarkTheme()) {
            darkColorScheme(primary = Color(0xFF8FA6FF), secondary = Sun)
        } else {
            lightColorScheme(primary = ElectricBlue, secondary = Sun, secondaryContainer = Color(0xFFFFF1B8))
        }
    MaterialTheme(colorScheme = colors, content = content)
}
