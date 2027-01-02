package io.github.vincpad.farouk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.domain.BulkPlan
import io.github.vincpad.farouk.domain.Due
import java.time.LocalDate

/** Multiple selection in a task list: a tap selects instead of opening. */
class TaskSelection {
    var active by mutableStateOf(false)
    val ids = mutableStateListOf<String>()

    fun has(id: String) = id in ids

    fun toggle(id: String) {
        if (!ids.remove(id)) ids.add(id)
    }

    fun clear() {
        ids.clear()
        active = false
    }
}

/** Bottom bar of the selection mode: one date, another project, grouping. */
@Composable
fun SelectionBar(
    selection: TaskSelection,
    tasks: List<TaskEntity>,
    projects: List<ProjectEntity>,
    projectTitles: Map<String, String>,
    dueCounts: Map<LocalDate, Int>,
    onSetDue: (List<String>, Due) -> Unit,
    onMove: (List<String>, String) -> Unit,
    onGroup: (List<String>, String, String) -> Unit,
) {
    val selected = selection.ids.mapNotNull { id -> tasks.firstOrNull { it.id == id } }
    var editDue by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(false) }
    // Hidden while its own panels are open (the keyboard would push it up).
    if (!editDue &&
        !grouping
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.testTag("selection-bar")) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (selected.isEmpty()) {
                            stringResource(R.string.select_hint)
                        } else {
                            pluralStringResource(R.plurals.selected_count, selected.size, selected.size)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = selection::clear) { Icon(Icons.Default.Close, stringResource(R.string.select_done)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BarAction(Icons.Outlined.CalendarMonth, stringResource(R.string.select_date), selected.isNotEmpty()) { editDue = true }
                    Box {
                        BarAction(Icons.Outlined.DriveFileMove, stringResource(R.string.select_move), selected.isNotEmpty()) {
                            moveMenu =
                                true
                        }
                        DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                            for (p in projects) {
                                DropdownMenuItem(text = { Text(projectTitles[p.id] ?: p.name) }, onClick = {
                                    moveMenu = false
                                    onMove(selected.map { it.id }, p.id)
                                    selection.clear()
                                })
                            }
                        }
                    }
                    BarAction(Icons.Outlined.AccountTree, stringResource(R.string.select_group), selected.size >= 2) { grouping = true }
                }
            }
        }
    }
    if (editDue) {
        DueDateSheet(
            initial = Due(null),
            today = LocalDate.now(),
            taskCounts = dueCounts,
            onDismiss = { editDue = false },
            onSave = {
                onSetDue(selected.map { t -> t.id }, it)
                editDue = false
                selection.clear()
            },
        )
    }
    if (grouping) {
        GroupSheet(
            candidates = BulkPlan.parentCandidates(selected),
            onDismiss = { grouping = false },
            onGroup = { parentId, title ->
                onGroup(selected.map { it.id }, parentId, title)
                grouping = false
                selection.clear()
            },
        )
    }
}

@Composable
private fun BarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("select-action:$label")) {
        Icon(icon, null)
        Text(label, modifier = Modifier.padding(start = 6.dp))
    }
}

/** Grouping: under one of the selected top-level tasks, or under a new one. */
@Composable
private fun GroupSheet(
    candidates: List<TaskEntity>,
    onDismiss: () -> Unit,
    onGroup: (parentId: String, newTitle: String) -> Unit,
) {
    var choice by remember { mutableStateOf(candidates.firstOrNull()?.id.orEmpty()) }
    var title by remember { mutableStateOf("") }
    InstantSheet(onDismiss) {
        Text(stringResource(R.string.group_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
        for (c in candidates) {
            GroupChoice(stringResource(R.string.group_under, c.title), choice == c.id) { choice = c.id }
        }
        GroupChoice(stringResource(R.string.group_new), choice.isEmpty()) { choice = "" }
        if (choice.isEmpty()) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.group_new_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("group-title"),
            )
        }
        Row(Modifier.align(Alignment.End).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(
                onClick = { onGroup(choice, title) },
                enabled = choice.isNotEmpty() || title.isNotBlank(),
                modifier = Modifier.testTag("group-confirm"),
            ) { Text(stringResource(R.string.group_confirm)) }
        }
    }
}

@Composable
private fun GroupChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
