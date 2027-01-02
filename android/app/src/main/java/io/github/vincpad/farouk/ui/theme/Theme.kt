package io.github.vincpad.farouk.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * « Verre minéral »: dark only (the user's choice), translucent teal-slate
 * glass over a deep mineral background, teal / aqua accents, green kept for
 * everything « Aujourd'hui ». Contrast (WCAG) of text on glass is at least
 * 4.5:1, checked on the composited colours (glass over the background).
 * The widget uses the same tokens (widget/TaskWidget.kt, res/drawable/widget_*).
 */
object Mineral {
    // Background: teal glow at the top fading into deep slate.
    val GlowTop = Color(0xFF13292E)
    val Deep = Color(0xFF0C1A1E)
    val Abyss = Color(0xFF081215)

    // Frosted glass: tinted fill and a fine light border (~12 %).
    val Glass = Color(0x1AA6DCDD)
    val GlassStrong = Color(0x29A6DCDD)
    val GlassBorder = Color(0x1FFFFFFF)

    /** Opaque glass, for menus, sheets and dialogs drawn over content. */
    val Panel = Color(0xFF15282C)
    val PanelHigh = Color(0xFF1B3136)
    val PanelHighest = Color(0xFF223A40)

    // Text.
    val Ink = Color(0xFFE4EEEE)
    val InkMuted = Color(0xFFA3B8BA)

    // Accents.
    val Teal = Color(0xFF67C9CF)
    val TealFill = Color(0xFF2A9AA5)
    val TealDeep = Color(0xFF1F5E66)
    val Aqua = Color(0xFF8FBFC3)

    /** Everything « Aujourd'hui »: tab, section, date. */
    val Today = Color(0xFF5FD38D)

    /** Overdue dates: desaturated coral. */
    val Coral = Color(0xFFE8907F)
}

// The app icon's colours (electric blue fish on yellow) stay for the icon only.
val Sun = Color(0xFFFFCC00)

val P1 = Color(0xFFF08A7E)
val P2 = Color(0xFFF2A65A)
val P3 = Color(0xFF6BB8E8)
val P4 = Color(0xFF8FA3A6)
val Overdue = Mineral.Coral
val DueToday = Mineral.Today

/** Later dates: soft aqua, so green means « today » only. */
val DueLater = Mineral.Aqua

/** Deepest background colour, also used by the XML theme (res/values/colors.xml). */
val Night = Mineral.Abyss

fun priorityColor(priority: Int) =
    when (priority) {
        1 -> P1
        2 -> P2
        3 -> P3
        else -> P4
    }

private val FaroukDark =
    darkColorScheme(
        primary = Mineral.Teal,
        onPrimary = Color(0xFF04282C),
        primaryContainer = Mineral.TealDeep,
        onPrimaryContainer = Color(0xFFCDF3F4),
        secondary = Mineral.Today,
        onSecondary = Color(0xFF05301A),
        secondaryContainer = Color(0xFF1D4A35),
        onSecondaryContainer = Color(0xFFC6F2D6),
        tertiary = Mineral.Aqua,
        // Transparent: the mineral background (MineralBackground) shows through
        // Scaffolds, top bars and list items.
        background = Color.Transparent,
        onBackground = Mineral.Ink,
        surface = Color.Transparent,
        onSurface = Mineral.Ink,
        surfaceVariant = Mineral.PanelHigh,
        onSurfaceVariant = Mineral.InkMuted,
        surfaceContainerLowest = Mineral.Abyss,
        surfaceContainerLow = Mineral.Panel,
        surfaceContainer = Mineral.Panel,
        surfaceContainerHigh = Mineral.PanelHigh,
        surfaceContainerHighest = Mineral.PanelHighest,
        inverseSurface = Mineral.Ink,
        inverseOnSurface = Mineral.Deep,
        outline = Color(0xFF6F8A8D),
        outlineVariant = Color(0xFF2B4247),
        error = Mineral.Coral,
        onError = Color(0xFF3A0D06),
        scrim = Color(0xFF000000),
    )

/** Deep mineral background with a teal glow at the top. */
val MineralBrush =
    Brush.linearGradient(
        colors = listOf(Mineral.GlowTop, Mineral.Deep, Mineral.Abyss),
        start = Offset(0f, 0f),
        end = Offset(600f, 2400f),
    )

@Composable
fun MineralBackground(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(MineralBrush)) { content() }
}

/** Frosted glass card: translucent tinted fill, fine light border. */
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(16.dp),
    fill: Color = Mineral.Glass,
): Modifier = clip(shape).background(fill, shape).border(1.dp, Mineral.GlassBorder, shape)

/**
 * [background]: false for translucent windows (quick add) that show the
 * previous screen behind their own panel.
 */
@Composable
fun FaroukTheme(
    background: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = FaroukDark) {
        if (background) MineralBackground(content) else content()
    }
}
