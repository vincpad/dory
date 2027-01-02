package io.github.vincpad.farouk.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.domain.Due
import io.github.vincpad.farouk.domain.DueDates
import java.time.LocalDate

/**
 * Quick add: the text saved as typed with a project, date and priority (➜),
 * or analyzed by /api/parse into an editable preview (« Analyser »).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
    projectId: String = "",
    vm: QuickAddViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    val context = LocalContext.current
    var editDue by remember { mutableStateOf(false) }
    // Direct add: chosen project ("" = the default), date and priority.
    var project by remember { mutableStateOf("") }
    var due by remember { mutableStateOf(Due(null)) }
    var priority by remember { mutableStateOf(4) }
    var pickDue by remember { mutableStateOf(false) }
    var projectMenu by remember { mutableStateOf(false) }
    var priorityMenu by remember { mutableStateOf(false) }
    val dueCounts by vm.dueCounts.collectAsStateWithLifecycle()
    InstantSheet(onDismiss = {
        vm.reset()
        onDismiss()
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val s = state) {
                is QuickAddState.Preview -> {
                    val d = s.draft
                    OutlinedTextField(
                        value = d.title,
                        onValueChange = { v -> vm.edit { it.copy(title = v) } },
                        label = { Text(stringResource(R.string.task_title)) },
                        modifier = Modifier.fillMaxWidth().testTag("preview-title"),
                    )
                    // The date chip opens the date panel (fix what the analysis got wrong).
                    FilterChip(
                        selected = d.dueDate.isNotEmpty(),
                        onClick = { editDue = true },
                        label = {
                            Text(
                                DueDates.summary(
                                    Due(d.dueDate.takeIf { it.isNotEmpty() }?.let(LocalDate::parse), d.dueTime, d.rrule),
                                    LocalDate.now(),
                                ),
                            )
                        },
                        modifier = Modifier.testTag("preview-date"),
                    )
                    if (editDue) {
                        DueDateSheet(
                            initial = Due(d.dueDate.takeIf { it.isNotEmpty() }?.let(LocalDate::parse), d.dueTime, d.rrule),
                            today = LocalDate.now(),
                            taskCounts = dueCounts,
                            onDismiss = { editDue = false },
                            onSave = { due ->
                                vm.edit {
                                    it.copy(
                                        dueDate = due.date?.toString().orEmpty(),
                                        dueTime = if (due.date == null) "" else due.time,
                                        rrule = if (due.date == null) "" else due.rrule,
                                    )
                                }
                                editDue = false
                            },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (p in 1..4) {
                            FilterChip(selected = d.priority == p, onClick = { vm.edit { it.copy(priority = p) } }, label = { Text("P$p") })
                        }
                    }
                    for (sub in d.subtasks) Text("☐ ${sub.title}", style = MaterialTheme.typography.bodyMedium)
                    if (s.simulated) {
                        Text(
                            stringResource(R.string.parse_simulated),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = vm::reset) { Text(stringResource(R.string.cancel)) }
                        Button(onClick = {
                            if (projectId.isNotEmpty() && d.projectId.isEmpty()) vm.edit { it.copy(projectId = projectId) }
                            vm.save { title ->
                                onMessage(context.getString(R.string.saved, title))
                                onDismiss()
                            }
                        }, modifier = Modifier.testTag("preview-save")) { Text(stringResource(R.string.save)) }
                    }
                }
                else -> {
                    // Typed as is (➜), or analyzed by the LLM (« Analyser »): the
                    // chosen project and date then fill what the analysis left out.
                    val projects by vm.projects.collectAsStateWithLifecycle()
                    val inboxId by vm.inboxId.collectAsStateWithLifecycle()
                    val chosen = project.ifEmpty { projectId.ifEmpty { inboxId } }
                    val analyzing = state is QuickAddState.Analyzing
                    val send = {
                        if (text.isNotBlank()) {
                            vm.createDirect(text, chosen, due, priority) { title ->
                                onMessage(context.getString(R.string.saved, title))
                                onDismiss()
                            }
                        }
                    }
                    val focus = remember { FocusRequester() }
                    val keyboard = LocalSoftwareKeyboardController.current
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    TextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text(stringResource(R.string.quick_add_title_hint)) },
                        textStyle = MaterialTheme.typography.titleLarge,
                        colors =
                            TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("quick-add-text"),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        ) {
                            AssistChip(
                                onClick = {
                                    keyboard?.hide()
                                    pickDue = true
                                },
                                label = {
                                    Text(
                                        if (due.date ==
                                            null
                                        ) {
                                            stringResource(R.string.quick_add_date)
                                        } else {
                                            DueDates.summary(due, LocalDate.now())
                                        },
                                    )
                                },
                                leadingIcon = { Icon(Icons.Outlined.CalendarToday, null, Modifier.size(18.dp)) },
                                modifier = Modifier.testTag("quick-add-date"),
                            )
                            Box {
                                val current = projects.firstOrNull { it.id == chosen }
                                AssistChip(
                                    onClick = { projectMenu = true },
                                    label = { Text(current?.name ?: stringResource(R.string.task_project)) },
                                    leadingIcon = {
                                        Icon(
                                            if (current?.isInbox != false) Icons.Outlined.Inbox else Icons.Outlined.Folder,
                                            null,
                                            Modifier.size(18.dp),
                                        )
                                    },
                                    modifier = Modifier.testTag("quick-add-project"),
                                )
                                DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                                    for (p in projects) {
                                        DropdownMenuItem(text = { Text(p.name) }, onClick = {
                                            project = p.id
                                            projectMenu = false
                                        })
                                    }
                                }
                            }
                            Box {
                                AssistChip(
                                    onClick = { priorityMenu = true },
                                    label = { Text(if (priority < 4) "P$priority" else stringResource(R.string.quick_add_priority)) },
                                    leadingIcon = { Icon(Icons.Outlined.Flag, null, Modifier.size(18.dp)) },
                                )
                                DropdownMenu(expanded = priorityMenu, onDismissRequest = { priorityMenu = false }) {
                                    for (p in 1..4) {
                                        DropdownMenuItem(text = { Text("P$p") }, onClick = {
                                            priority = p
                                            priorityMenu = false
                                        })
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                vm.analyze(
                                    text,
                                    onSavedRaw = {
                                        onMessage(context.getString(R.string.saved_offline))
                                        onDismiss()
                                    },
                                ) { d ->
                                    d.copy(
                                        projectId = d.projectId.ifEmpty { project.ifEmpty { projectId } },
                                        dueDate = d.dueDate.ifEmpty { due.date?.toString().orEmpty() },
                                        dueTime = if (d.dueDate.isEmpty() && due.date != null) due.time else d.dueTime,
                                        rrule = if (d.dueDate.isEmpty() && due.date != null) due.rrule else d.rrule,
                                        priority = if (d.priority == 4) priority else d.priority,
                                    )
                                }
                            },
                            enabled = text.isNotBlank() && !analyzing,
                            modifier = Modifier.testTag("analyze"),
                        ) {
                            if (analyzing) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.AutoAwesome, stringResource(R.string.quick_add_analyze))
                            }
                        }
                        FilledIconButton(
                            onClick = send,
                            enabled = text.isNotBlank() && !analyzing,
                            modifier = Modifier.size(52.dp).testTag("quick-add-send"),
                        ) { Icon(Icons.Filled.ArrowUpward, stringResource(R.string.quick_add_send)) }
                    }
                    if (pickDue) {
                        DueDateSheet(
                            initial = due,
                            today = LocalDate.now(),
                            taskCounts = dueCounts,
                            onDismiss = { pickDue = false },
                            onSave = {
                                due = it
                                pickDue = false
                            },
                        )
                    }
                }
            }
        }
    }
}
