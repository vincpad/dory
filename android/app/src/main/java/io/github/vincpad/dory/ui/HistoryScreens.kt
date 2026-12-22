package io.github.vincpad.dory.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.dory.R
import io.github.vincpad.dory.domain.History
import io.github.vincpad.dory.domain.TrashItem
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

@Composable
private fun Empty(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(24.dp),
    )
}

@Composable
private fun DayHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** « Terminées »: completed tasks by day, with « Rouvrir ». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoneScreen(
    onOpenTask: (String) -> Unit,
    onBack: () -> Unit,
    vm: HistoryViewModel = hiltViewModel(),
) {
    val days by vm.done.collectAsStateWithLifecycle()
    val projects by vm.projectTitles.collectAsStateWithLifecycle()
    val today = LocalDate.now(ZoneId.of("Europe/Paris"))
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.history_done)) }, navigationIcon = { BackButton(onBack) })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (days.isEmpty()) item { Empty(stringResource(R.string.history_done_empty)) }
            days.forEach { day ->
                item(key = "day:${day.date}") { DayHeader(History.dayTitle(day.date, today)) }
                items(day.tasks, key = { it.id }) { task ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TaskRowItem(
                            task = task,
                            today = today,
                            projectTitle = projects[task.projectId],
                            parentTitle = null,
                            progress = null,
                            onToggle = { vm.reopen(task) },
                            onOpen = { onOpenTask(task.id) },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { vm.reopen(task) },
                            modifier = Modifier.padding(end = 8.dp).testTag("reopen:${task.title}"),
                        ) { Text(stringResource(R.string.history_reopen)) }
                    }
                }
            }
        }
    }
}

/** « Corbeille »: size, restore, empty for good. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    onBack: () -> Unit,
    vm: HistoryViewModel = hiltViewModel(),
) {
    val items by vm.trash.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val projects by vm.projectTitles.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val offline = stringResource(R.string.history_offline)
    LaunchedEffect(Unit) { vm.loadStats() }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.history_trash)) }, navigationIcon = { BackButton(onBack) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item("summary") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val s = stats
                        Text(
                            if (s == null) {
                                pluralStringResource(R.plurals.history_tasks, items.size, items.size)
                            } else {
                                pluralStringResource(R.plurals.history_tasks, s.count.toInt(), s.count.toInt()) + " · " +
                                    History.formatBytes(s.bytes)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f).testTag("trash-summary"),
                        )
                        TextButton(
                            onClick = { confirm = true },
                            enabled = items.isNotEmpty() || (stats?.count ?: 0) > 0,
                            modifier = Modifier.testTag("trash-empty"),
                        ) { Text(stringResource(R.string.history_empty_trash), color = MaterialTheme.colorScheme.error) }
                    }
                    Text(
                        stringResource(R.string.history_shared_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (items.isEmpty()) item { Empty(stringResource(R.string.history_trash_empty)) }
            items(items, key = { it.task.id }) { item -> TrashRow(item, projects, onRestore = { vm.restore(item) }) }
        }
    }

    if (confirm) {
        val s = stats
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.history_empty_trash)) },
            text = {
                val n = s?.count?.toInt() ?: items.size
                Text(
                    pluralStringResource(R.plurals.history_confirm_empty, n, n, s?.let { History.formatBytes(it.bytes) } ?: "?"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    vm.emptyTrash { ok -> if (!ok) scope.launch { snackbar.showSnackbar(offline) } }
                }, modifier = Modifier.testTag("trash-confirm")) {
                    Text(stringResource(R.string.history_empty_trash), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun TrashRow(
    item: TrashItem,
    projects: Map<String, String>,
    onRestore: () -> Unit,
) {
    val project = projects[item.task.projectId]
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
            .testTag("trash:${item.task.title}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.task.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta =
                buildList {
                    add(project ?: stringResource(R.string.history_project_gone))
                    add(stringResource(R.string.history_deleted_on, History.stampDate(item.task.deletedAt, item.task.timezone)))
                    if (item.children.isNotEmpty()) {
                        add(pluralStringResource(R.plurals.history_with_subtasks, item.children.size, item.children.size))
                    }
                }
            Text(
                meta.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = onRestore,
            enabled = project != null,
            modifier = Modifier.testTag("restore:${item.task.title}"),
        ) { Text(stringResource(R.string.history_restore)) }
    }
}
