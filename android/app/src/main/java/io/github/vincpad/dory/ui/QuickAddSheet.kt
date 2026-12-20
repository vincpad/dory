package io.github.vincpad.dory.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.dory.R
import io.github.vincpad.dory.domain.Due
import io.github.vincpad.dory.domain.DueDates
import java.time.LocalDate

/** Text quick add: /api/parse, editable preview, save. Voice comes in phase 7. */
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
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.quick_add)) },
                        placeholder = { Text(stringResource(R.string.quick_add_hint)) },
                        modifier = Modifier.fillMaxWidth().testTag("quick-add-text"),
                    )
                    Button(
                        onClick = {
                            vm.analyze(text) {
                                onMessage(context.getString(R.string.saved_offline))
                                onDismiss()
                            }
                        },
                        enabled = text.isNotBlank() && state !is QuickAddState.Analyzing,
                        modifier = Modifier.testTag("analyze"),
                    ) {
                        Text(stringResource(if (state is QuickAddState.Analyzing) R.string.analyzing else R.string.analyze))
                    }
                }
            }
        }
    }
}
