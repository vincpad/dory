package io.github.vincpad.farouk.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.domain.Due
import io.github.vincpad.farouk.domain.DueDates
import io.github.vincpad.farouk.ui.theme.DueLater
import io.github.vincpad.farouk.ui.theme.DueToday
import io.github.vincpad.farouk.ui.theme.Overdue
import io.github.vincpad.farouk.ui.theme.glass
import io.github.vincpad.farouk.ui.theme.priorityColor
import java.time.LocalDate

/**
 * Task card: project, title, a Date row opening the date panel, then
 * description, priority and project buttons, and the subtasks. Texts are
 * saved when leaving the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailScreen(
    onBack: () -> Unit,
    vm: TaskDetailViewModel = hiltViewModel(),
) {
    val task by vm.task.collectAsStateWithLifecycle()
    val children by vm.children.collectAsStateWithLifecycle()
    val projects by vm.projects.collectAsStateWithLifecycle()
    val dueCounts by vm.dueCounts.collectAsStateWithLifecycle()
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var showDescription by remember { mutableStateOf(false) }
    var newSubtask by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editDue by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var projectMenu by remember { mutableStateOf(false) }
    var priorityMenu by remember { mutableStateOf(false) }

    LaunchedEffect(task?.id) {
        task?.let {
            title = it.title
            description = it.description
            showDescription = it.description.isNotEmpty()
        }
    }
    val t = task ?: return
    val today = LocalDate.now()

    // Leaving the screen (back, system back, navigation) keeps the edits.
    val latest by rememberUpdatedState(Triple(t, title, description))
    DisposableEffect(t.id) {
        onDispose {
            val (current, newTitle, newDescription) = latest
            if (newTitle.isNotBlank() && (newTitle.trim() != current.title || newDescription != current.description)) {
                vm.update { it.copy(title = newTitle.trim(), description = newDescription) }
            }
        }
    }
    val project = projects.firstOrNull { it.id == t.projectId }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onBack) },
                title = {
                    Box {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = t.parentId.isEmpty()) { projectMenu = true }
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                project?.name.orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                            if (t.parentId.isEmpty()) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                        }
                        DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                            for (p in projects.filter { !it.archived }) {
                                DropdownMenuItem(text = { Text(p.name) }, onClick = {
                                    projectMenu = false
                                    vm.update { it.copy(projectId = p.id) }
                                })
                            }
                        }
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                                menu = false
                                confirmDelete = true
                            })
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Card {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PriorityCircle(t) { vm.toggle(t.id) }
                    TextField(
                        value = title,
                        onValueChange = { title = it },
                        textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        colors = borderless(),
                        modifier = Modifier.fillMaxWidth().testTag("detail-title"),
                    )
                }
            }
            Card(Modifier.clickable { editDue = true }.testTag("detail-date")) {
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val date = t.dueDate.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
                    val color =
                        when {
                            date == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            date.isBefore(today) -> Overdue
                            date == today -> DueToday
                            else -> DueLater
                        }
                    Icon(Icons.Outlined.CalendarMonth, null, tint = color)
                    Text(
                        if (date == null) "Date" else DueDates.summary(Due(date, t.dueTime, t.rrule), today),
                        color = if (date == null) MaterialTheme.colorScheme.onSurfaceVariant else color,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            Card {
                Column(Modifier.padding(10.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailChip(Icons.Outlined.Notes, stringResource(R.string.task_description)) { showDescription = true }
                        Box {
                            DetailChip(
                                Icons.Outlined.Flag,
                                if (t.priority <
                                    4
                                ) {
                                    "${stringResource(R.string.task_priority)} P${t.priority}"
                                } else {
                                    stringResource(R.string.task_priority)
                                },
                                tint = priorityColor(t.priority),
                            ) { priorityMenu = true }
                            DropdownMenu(expanded = priorityMenu, onDismissRequest = { priorityMenu = false }) {
                                for (p in 1..4) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Outlined.Flag, null, tint = priorityColor(p)) },
                                        text = { Text("P$p") },
                                        onClick = {
                                            priorityMenu = false
                                            vm.update { it.copy(priority = p) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (showDescription) {
                        TextField(
                            value = description,
                            onValueChange = { description = it },
                            placeholder = { Text(stringResource(R.string.task_description)) },
                            colors = borderless(),
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("detail-description"),
                        )
                    }
                }
            }
            TaskPhotosCard(t, vm)
            if (t.parentId.isEmpty()) {
                if (children.isNotEmpty()) {
                    Text(
                        stringResource(R.string.subtasks),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 6.dp, top = 8.dp),
                    )
                    for (child in children) SubtaskLine(child, today, onToggle = { vm.toggle(child.id) })
                }
                Card {
                    val draft = newSubtask
                    if (draft == null) {
                        Row(
                            Modifier.fillMaxWidth().clickable { newSubtask = "" }.padding(16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                stringResource(R.string.add_subtask),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                            TextField(
                                value = draft,
                                onValueChange = { newSubtask = it },
                                placeholder = { Text(stringResource(R.string.add_subtask)) },
                                colors = borderless(),
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("add-subtask"),
                            )
                            TextButton(enabled = draft.isNotBlank(), onClick = {
                                vm.addSubtask(draft)
                                newSubtask = ""
                            }) { Text(stringResource(R.string.save)) }
                        }
                    }
                }
            }
        }
    }

    if (editDue) {
        DueDateSheet(
            initial = Due(t.dueDate.takeIf { it.isNotEmpty() }?.let(LocalDate::parse), t.dueTime, t.rrule),
            today = today,
            taskCounts = dueCounts,
            onDismiss = { editDue = false },
            onSave = {
                vm.setDue(it)
                editDue = false
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.delete_confirm)) },
            confirmButton = { TextButton(onClick = { vm.delete(onBack) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Card(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .glass()
            .then(modifier),
    ) { content() }
}

@Composable
private fun DetailChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null, tint = tint) },
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun SubtaskLine(
    task: TaskEntity,
    today: LocalDate,
    onToggle: () -> Unit,
) {
    Card {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PriorityCircle(task, onToggle)
            Column {
                Text(task.title, style = MaterialTheme.typography.bodyLarge)
                task.dueDate.takeIf { it.isNotEmpty() }?.let {
                    val date = LocalDate.parse(it)
                    Text(
                        DueDates.summary(Due(date, task.dueTime), today),
                        color =
                            if (date.isBefore(today)) {
                                Overdue
                            } else if (date == today) {
                                DueToday
                            } else {
                                DueLater
                            },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun borderless() =
    TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )
