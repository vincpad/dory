package io.github.vincpad.farouk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.Weekend
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vincpad.farouk.domain.Due
import io.github.vincpad.farouk.domain.DueDates
import io.github.vincpad.farouk.ui.theme.DueToday
import java.time.LocalDate
import java.time.YearMonth

private enum class Pane { CALENDAR, TIME, REPEAT }

/**
 * Date panel: shortcuts, a large calendar (12 months, Monday first, a dot on
 * days that already have tasks), time and repetition. Nothing is saved until
 * « Enregistrer ».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DueDateSheet(
    initial: Due,
    today: LocalDate,
    /** Open tasks per day (dots under the days). */
    taskCounts: Map<LocalDate, Int>,
    onDismiss: () -> Unit,
    onSave: (Due) -> Unit,
) {
    var due by remember { mutableStateOf(initial) }
    var pane by remember { mutableStateOf(Pane.CALENDAR) }
    InstantSheet(onDismiss, Modifier.fillMaxWidth().testTag("due-sheet")) {
        Text(
            DueDates.summary(due, today),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 12.dp).testTag("due-summary"),
        )
        when (pane) {
            Pane.CALENDAR -> {
                for (shortcut in DueDates.shortcuts(today)) {
                    val icon =
                        when (shortcut.label) {
                            "Aujourd'hui" -> Icons.Outlined.Today
                            "Demain" -> Icons.Outlined.LightMode
                            "Ce week-end" -> Icons.Outlined.Weekend
                            "Sans date" -> Icons.Outlined.EventBusy
                            else -> Icons.Outlined.CalendarMonth
                        }
                    OptionRow(
                        icon,
                        shortcut.label,
                        hint = shortcut.date?.let { DueDates.shortcutHint(it, today) }.orEmpty(),
                        selected = shortcut.date == due.date,
                        iconTint = DueToday.takeIf { shortcut.date == today },
                    ) { due = DueDates.withDate(due, shortcut.date) }
                }
                Spacer(Modifier.height(8.dp))
                Calendar(
                    selected = due.date,
                    today = today,
                    taskCounts = taskCounts,
                    modifier = Modifier.weight(1f, fill = false).height(360.dp),
                ) { due = DueDates.withDate(due, it) }
                Spacer(Modifier.height(8.dp))
                OptionRow(
                    Icons.Outlined.Schedule,
                    if (due.time.isEmpty()) "Ajouter une heure" else "Heure : ${due.time}",
                    enabled = due.date != null,
                    trailing = if (due.time.isNotEmpty()) ({ ClearButton { due = due.copy(time = "") } }) else null,
                ) { pane = Pane.TIME }
                OptionRow(
                    Icons.Outlined.Repeat,
                    due.date?.takeIf { due.rrule.isNotEmpty() }?.let { "Répéter : ${DueDates.repeatLabel(due.rrule, it)}" } ?: "Répéter",
                    enabled = due.date != null,
                    trailing = if (due.rrule.isNotEmpty()) ({ ClearButton { due = due.copy(rrule = "") } }) else null,
                ) { pane = Pane.REPEAT }
            }
            Pane.TIME -> {
                val (h, m) = due.time.split(":").let { if (it.size == 2) it[0].toInt() to it[1].toInt() else 9 to 0 }
                val state = rememberTimePickerState(initialHour = h, initialMinute = m, is24Hour = true)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state) }
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { pane = Pane.CALENDAR }) { Text("Retour") }
                    Button(onClick = {
                        due = due.copy(time = "%02d:%02d".format(state.hour, state.minute))
                        pane = Pane.CALENDAR
                    }) { Text("Choisir") }
                }
            }
            Pane.REPEAT -> {
                val date = due.date ?: today
                for (preset in DueDates.repeatPresets(date)) {
                    OptionRow(Icons.Outlined.Repeat, preset.label, selected = preset.rrule == due.rrule) {
                        due = due.copy(rrule = preset.rrule)
                        pane = Pane.CALENDAR
                    }
                }
                TextButton(onClick = { pane = Pane.CALENDAR }, modifier = Modifier.align(Alignment.End)) { Text("Retour") }
            }
        }
        if (pane == Pane.CALENDAR) {
            Row(Modifier.align(Alignment.End).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("Annuler") }
                Button(onClick = { onSave(due) }, modifier = Modifier.testTag("due-save")) { Text("Enregistrer") }
            }
        }
    }
}

@Composable
private fun ClearButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Effacer") }
}

@Composable
private fun OptionRow(
    icon: ImageVector,
    label: String,
    hint: String = "",
    selected: Boolean = false,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Row(
        Modifier
            .fillMaxWidth()
            .clip12()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("due-option:$label"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = if (enabled) iconTint ?: MaterialTheme.colorScheme.primary else color)
        Text(label, color = color, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (hint.isNotEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        trailing?.invoke()
    }
    Spacer(Modifier.height(4.dp))
}

private fun Modifier.clip12() = clip(RoundedCornerShape(12.dp))

@Composable
private fun Calendar(
    selected: LocalDate?,
    today: LocalDate,
    taskCounts: Map<LocalDate, Int>,
    modifier: Modifier,
    onPick: (LocalDate) -> Unit,
) {
    val first = YearMonth.from(selected?.takeIf { it.isBefore(today) } ?: today)
    val months = remember(first) { (0 until 13).map { first.plusMonths(it.toLong()) } }
    Column(
        modifier
            .clip12()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            for (d in listOf("L", "M", "M", "J", "V", "S", "D")) {
                Text(
                    d,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(Modifier.fillMaxWidth().testTag("due-calendar")) {
            items(months, key = { it.toString() }) { month ->
                Text(
                    DueDates.monthTitle(month),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                for (week in DueDates.monthGrid(month)) {
                    Row(Modifier.fillMaxWidth()) {
                        for (day in week) {
                            Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.Center) {
                                if (day != null) Day(day, day == selected, day == today, day.isBefore(today), taskCounts[day] ?: 0, onPick)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Day(
    day: LocalDate,
    selected: Boolean,
    isToday: Boolean,
    past: Boolean,
    count: Int,
    onPick: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (selected) colors.primary else colors.surfaceContainerHigh)
                .then(if (isToday && !selected) Modifier.border(2.dp, DueToday, CircleShape) else Modifier)
                .clickable { onPick(day) }
                .testTag("due-day:$day"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.dayOfMonth.toString(),
                color =
                    when {
                        selected -> colors.onPrimary
                        past -> colors.onSurfaceVariant.copy(alpha = 0.5f)
                        else -> colors.onSurface
                    },
                fontWeight = if (isToday) FontWeight.Bold else null,
            )
        }
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(4.dp)
                .clip(CircleShape)
                .background(if (count > 0) colors.onSurfaceVariant else colors.surfaceContainerHigh),
        )
    }
}
