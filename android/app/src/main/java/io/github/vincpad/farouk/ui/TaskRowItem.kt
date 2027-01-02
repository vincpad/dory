package io.github.vincpad.farouk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.domain.Progress
import io.github.vincpad.farouk.domain.TaskViews
import io.github.vincpad.farouk.ui.theme.DueLater
import io.github.vincpad.farouk.ui.theme.DueToday
import io.github.vincpad.farouk.ui.theme.Mineral
import io.github.vincpad.farouk.ui.theme.Night
import io.github.vincpad.farouk.ui.theme.Overdue
import io.github.vincpad.farouk.ui.theme.P2
import io.github.vincpad.farouk.ui.theme.glass
import io.github.vincpad.farouk.ui.theme.priorityColor
import java.time.LocalDate

@Composable
fun PriorityCircle(
    task: TaskEntity,
    onToggle: () -> Unit,
) {
    val done = task.status == "done"
    val label =
        if (done) stringResource(R.string.reopen_task, task.title) else stringResource(R.string.complete_task, task.title)
    val color = priorityColor(task.priority)
    Box(
        modifier =
            Modifier
                .padding(top = 2.dp)
                .size(22.dp)
                .background(if (done) color else color.copy(alpha = 0.1f), CircleShape)
                .border(2.dp, color, CircleShape)
                .combinedClickable(onClick = onToggle)
                .semantics {
                    contentDescription = label
                    role = Role.Checkbox
                }.testTag("check:${task.title}"),
        contentAlignment = Alignment.Center,
    ) {
        if (done) Text("✓", color = Night, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun TaskRowItem(
    task: TaskEntity,
    today: LocalDate,
    projectTitle: String?,
    parentTitle: String?,
    progress: Progress?,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    indent: Boolean = false,
    /** null: no subtasks to fold; else whether they are hidden. */
    collapsed: Boolean? = null,
    onToggleCollapse: () -> Unit = {},
    /** In selection mode: whether this task is selected. */
    selected: Boolean = false,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = if (indent) 40.dp else 12.dp, end = 12.dp, top = 3.dp, bottom = 3.dp)
            .glass(RoundedCornerShape(16.dp), if (selected) MaterialTheme.colorScheme.primaryContainer else Mineral.Glass)
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
            .testTag("task:${task.title}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PriorityCircle(task, onToggle)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            parentTitle?.let {
                Text("$it ›", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                task.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (task.status == "done") TextDecoration.LineThrough else null,
                color = if (task.status == "done") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Meta(task, today, projectTitle, progress)
        }
        if (selected) {
            Icon(
                Icons.Default.Check,
                stringResource(R.string.select_start),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(end = 6.dp).testTag("selected:${task.title}"),
            )
        }
        if (collapsed != null) {
            IconButton(onClick = onToggleCollapse, modifier = Modifier.size(32.dp).testTag("fold:${task.title}")) {
                Icon(
                    if (collapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                    stringResource(if (collapsed) R.string.show_subtasks else R.string.hide_subtasks),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Meta(
    task: TaskEntity,
    today: LocalDate,
    projectTitle: String?,
    progress: Progress?,
) {
    val parts = mutableListOf<Pair<String, Color?>>()
    if (task.status == "to_parse") parts += stringResource(R.string.to_parse) to P2
    if (task.dueDate.isNotEmpty()) {
        val date = LocalDate.parse(task.dueDate)
        val label =
            buildString {
                append(TaskViews.formatDue(date, today))
                if (task.dueTime.isNotEmpty()) append(" ${task.dueTime}")
                if (task.rrule.isNotEmpty()) append(" ↻")
            }
        parts +=
            label to
            when {
                task.status != "done" && date.isBefore(today) -> Overdue
                date == today -> DueToday
                else -> DueLater
            }
    }
    if (task.photos.isNotEmpty()) parts += "📷 ${task.photos.size}" to null
    if (progress != null && progress.total > 0) parts += "☑ ${progress.done}/${progress.total}" to null
    projectTitle?.let { parts += it to null }
    if (parts.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((text, color) in parts) {
            if (color == DueToday || color == DueLater || color == Overdue) {
                Icon(Icons.Outlined.CalendarMonth, null, tint = color, modifier = Modifier.size(14.dp).padding(end = 0.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
