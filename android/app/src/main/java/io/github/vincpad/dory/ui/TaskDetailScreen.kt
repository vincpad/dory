package io.github.vincpad.dory.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.dory.R
import io.github.vincpad.dory.domain.TaskViews
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailScreen(
    onBack: () -> Unit,
    vm: TaskDetailViewModel = hiltViewModel(),
) {
    val task by vm.task.collectAsStateWithLifecycle()
    val children by vm.children.collectAsStateWithLifecycle()
    val projects by vm.projects.collectAsStateWithLifecycle()
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var subtask by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var projectMenu by remember { mutableStateOf(false) }

    LaunchedEffect(task?.id) {
        task?.let {
            title = it.title
            description = it.description
        }
    }
    val t = task ?: return
    val today = LocalDate.now()

    fun saveTexts() {
        if (title.isNotBlank() && (title != t.title || description != t.description)) {
            vm.update { it.copy(title = title.trim(), description = description) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    BackButton {
                        saveTexts()
                        onBack()
                    }
                },
                actions = {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PriorityCircle(t) { vm.toggle(t.id) }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.task_title)) },
                    modifier = Modifier.fillMaxWidth().testTag("detail-title"),
                )
            }
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.task_description)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { pickDate = true },
                    label = {
                        Text(
                            if (t.dueDate.isEmpty()) {
                                stringResource(
                                    R.string.task_no_date,
                                )
                            } else {
                                TaskViews.formatDue(LocalDate.parse(t.dueDate), today)
                            },
                        )
                    },
                )
                AssistChip(
                    onClick = { pickTime = true },
                    enabled = t.dueDate.isNotEmpty(),
                    label = { Text(t.dueTime.ifEmpty { stringResource(R.string.task_no_time) }) },
                )
                if (t.dueDate.isNotEmpty()) {
                    TextButton(onClick = { vm.update { it.copy(dueDate = "", dueTime = "") } }) { Text(stringResource(R.string.clear)) }
                }
            }
            Text(stringResource(R.string.task_priority), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in 1..4) {
                    FilterChip(selected = t.priority == p, onClick = { vm.update { it.copy(priority = p) } }, label = { Text("P$p") })
                }
            }
            if (t.parentId.isEmpty()) {
                Text(stringResource(R.string.task_project), style = MaterialTheme.typography.labelLarge)
                AssistChip(
                    onClick = { projectMenu = true },
                    label = { Text(projects.firstOrNull { it.id == t.projectId }?.name.orEmpty()) },
                )
                DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                    for (p in projects.filter { !it.archived }) {
                        DropdownMenuItem(text = { Text(p.name) }, onClick = {
                            projectMenu = false
                            vm.update { it.copy(projectId = p.id) }
                        })
                    }
                }
            }
            if (t.rrule.isNotEmpty()) {
                Text("${stringResource(R.string.task_recurrence)} : ↻ ${t.rrule}", style = MaterialTheme.typography.bodyMedium)
            }
            if (t.parentId.isEmpty()) {
                Text(stringResource(R.string.subtasks), style = MaterialTheme.typography.titleSmall)
                for (child in children) {
                    TaskRowItem(child, today, null, null, null, onToggle = { vm.toggle(child.id) }, onOpen = {})
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = subtask,
                        onValueChange = { subtask = it },
                        label = { Text(stringResource(R.string.add_subtask)) },
                        modifier = Modifier.weight(1f).testTag("add-subtask"),
                        singleLine = true,
                    )
                    TextButton(enabled = subtask.isNotBlank(), onClick = {
                        vm.addSubtask(subtask)
                        subtask = ""
                    }) { Text(stringResource(R.string.save)) }
                }
            }
            TextButton(onClick = { saveTexts() }, enabled = title.isNotBlank()) { Text(stringResource(R.string.save)) }
        }
    }

    if (pickDate) {
        val state =
            rememberDatePickerState(
                initialSelectedDateMillis =
                    (
                        if (t.dueDate.isEmpty()) {
                            today
                        } else {
                            LocalDate.parse(
                                t.dueDate,
                            )
                        }
                    ).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val d =
                            Instant
                                .ofEpochMilli(ms)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toString()
                        vm.update { it.copy(dueDate = d) }
                    }
                    pickDate = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
    if (pickTime) {
        val (h, m) = t.dueTime.split(":").let { if (it.size == 2) it[0].toInt() to it[1].toInt() else 9 to 0 }
        val state = rememberTimePickerState(initialHour = h, initialMinute = m, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = {
                    vm.update { it.copy(dueTime = "%02d:%02d".format(state.hour, state.minute)) }
                    pickTime = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    vm.update { it.copy(dueTime = "") }
                    pickTime = false
                }) { Text(stringResource(R.string.clear)) }
            },
            text = { TimePicker(state) },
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
