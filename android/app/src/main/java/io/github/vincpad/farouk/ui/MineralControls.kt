package io.github.vincpad.farouk.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.vincpad.farouk.ui.theme.Mineral

/** Bottom bar: frosted, a little darker than the cards. */
val NavBarGlass = Color(0xE60A1619)

/** « Aujourd'hui » stays green; the other tabs use the teal accent. */
@Composable
fun mineralNavColors(today: Boolean): NavigationBarItemColors {
    val accent = if (today) Mineral.Today else Mineral.Teal
    return NavigationBarItemDefaults.colors(
        selectedIconColor = accent,
        selectedTextColor = accent,
        indicatorColor = accent.copy(alpha = 0.18f),
        unselectedIconColor = Mineral.InkMuted,
        unselectedTextColor = Mineral.InkMuted,
    )
}

/** Space filter pill: glass when off, deep teal with a teal edge when on. */
@Composable
fun MineralChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = RoundedCornerShape(12.dp),
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = Mineral.Glass,
                labelColor = Mineral.Ink,
                selectedContainerColor = Mineral.TealDeep,
                selectedLabelColor = Color(0xFFE4F7F7),
            ),
        border = BorderStroke(1.dp, if (selected) Mineral.Teal.copy(alpha = 0.55f) else Mineral.GlassBorder),
        modifier = modifier,
    )
}

/** Main action (+): teal fill, white icon (3.4:1, above 3:1 for icons). */
@Composable
fun MineralFab(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingActionButton(
        onClick = onClick,
        containerColor = Mineral.TealFill,
        contentColor = Color.White,
        shape = RoundedCornerShape(18.dp),
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 2.dp),
        modifier = modifier,
    ) { Icon(icon, description) }
}

/** Secondary action (mic): discreet glass with a teal icon. */
@Composable
fun MineralSmallFab(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = Mineral.PanelHighest,
        contentColor = Mineral.Teal,
        shape = RoundedCornerShape(12.dp),
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
        modifier = modifier,
    ) { Icon(icon, description) }
}
