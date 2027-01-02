package io.github.vincpad.farouk.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.domain.Section
import io.github.vincpad.farouk.domain.TaskViews
import io.github.vincpad.farouk.domain.View
import io.github.vincpad.farouk.quickadd.QuickAddActivity
import io.github.vincpad.farouk.ui.theme.DueToday
import io.github.vincpad.farouk.ui.theme.Mineral
import io.github.vincpad.farouk.ui.theme.Overdue
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

enum class Tab(
    val label: Int,
) {
    TODAY(R.string.nav_today),
    UPCOMING(R.string.nav_upcoming),
    ALL(R.string.nav_all),
    PROJECTS(R.string.nav_projects),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenTask: (String) -> Unit,
    onOpenProject: (String) -> Unit,
    onLogout: () -> Unit,
    onOpenDone: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var quickAdd by rememberSaveable { mutableStateOf(false) }

    /** Project being edited; NEW_PROJECT for a creation. */
    var projectDialog by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<ProjectEntity?>(null) }
    var confirmLeave by remember { mutableStateOf<ProjectEntity?>(null) }
    var menu by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val selection = remember { TaskSelection() }
    // A selection belongs to the list it was made in.
    LaunchedEffect(tab) { selection.clear() }
    BackHandler(enabled = selection.active) { selection.clear() }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(tab.label)) },
                    actions = {
                        if (pending > 0) {
                            Text(
                                stringResource(R.string.pending_changes, pending),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.testTag("pending"),
                            )
                        }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (tab != Tab.PROJECTS) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.select_start)) }, onClick = {
                                    menu = false
                                    selection.active = true
                                }, modifier = Modifier.testTag("menu-select"))
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.history_done)) }, onClick = {
                                menu = false
                                onOpenDone()
                            }, modifier = Modifier.testTag("menu-done"))
                            DropdownMenuItem(text = { Text(stringResource(R.string.history_trash)) }, onClick = {
                                menu = false
                                onOpenTrash()
                            }, modifier = Modifier.testTag("menu-trash"))
                            DropdownMenuItem(text = { Text(stringResource(R.string.refresh)) }, onClick = {
                                menu = false
                                vm.refresh()
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.logout)) }, onClick = {
                                menu = false
                                onLogout()
                            })
                        }
                    },
                )
                PermissionBanners(vm.reminders)
                val activity = LocalActivity.current
                LaunchedEffect(Unit) { activity?.let { vm.push.register(it) } }
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MineralChip(state.spaceFilter.isEmpty(), stringResource(R.string.all_spaces), { vm.setSpaceFilter("") })
                    for (space in state.spaces) {
                        MineralChip(state.spaceFilter == space.id, space.name, { vm.setSpaceFilter(space.id) })
                    }
                }
            }
        },
        bottomBar = {
            if (selection.active) {
                HomeSelectionBar(selection, state, vm) { scope.launch { snackbar.showSnackbar(it) } }
                return@Scaffold
            }
            NavigationBar(containerColor = NavBarGlass) {
                for (t in Tab.entries) {
                    val icon =
                        when (t) {
                            Tab.TODAY -> Icons.Default.Today
                            Tab.UPCOMING -> Icons.Default.DateRange
                            Tab.ALL -> Icons.AutoMirrored.Filled.List
                            Tab.PROJECTS -> Icons.Default.Folder
                        }
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(icon, null) },
                        label = { Text(stringResource(t.label)) },
                        colors = mineralNavColors(today = t == Tab.TODAY),
                    )
                }
            }
        },
        floatingActionButton = {
            if (selection.active) return@Scaffold
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val context = LocalContext.current
                MineralSmallFab(
                    Icons.Default.Mic,
                    stringResource(R.string.shortcut_voice),
                    { context.startActivity(QuickAddActivity.intent(context, QuickAddActivity.MODE_VOICE)) },
                    Modifier.testTag("voice-add"),
                )
                MineralFab(Icons.Default.Add, stringResource(R.string.quick_add), { quickAdd = true }, Modifier.testTag("quick-add"))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(isRefreshing = syncing, onRefresh = vm::refresh, modifier = Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                Tab.TODAY -> TaskSections(state.today, View.TODAY, state, onOpenTask, vm::toggle, selection)
                Tab.UPCOMING -> TaskSections(state.upcoming, View.UPCOMING, state, onOpenTask, vm::toggle, selection)
                Tab.ALL -> TaskSections(state.all, View.ALL, state, onOpenTask, vm::toggle, selection)
                Tab.PROJECTS ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        item(key = "new-project") {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.project_new)) },
                                leadingContent = { Icon(Icons.Default.Add, null) },
                                modifier = Modifier.fillMaxWidth().testTag("new-project").clickableNoRipple { projectDialog = NEW_PROJECT },
                            )
                        }
                        for ((space, projects) in state.projectsBySpace) {
                            item(key = "space-${space.id}") {
                                Text(
                                    space.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                                )
                            }
                            items(projects, key = { it.id }) { p ->
                                ListItem(
                                    headlineContent = { Text(p.name) },
                                    leadingContent = { ProjectDot(p.color.ifEmpty { space.color }) },
                                    trailingContent = {
                                        if (!p.isInbox) {
                                            ProjectMenu(
                                                project = p,
                                                isOwner = p.ownerId == state.userId,
                                                onEdit = { projectDialog = p.id },
                                                onArchive = { vm.archiveProject(p.id, true) },
                                                onDelete = { confirmDelete = p },
                                                onLeave = { confirmLeave = p },
                                            )
                                        }
                                    },
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .testTag(
                                                "project:${p.name}",
                                            ).clickableNoRipple { onOpenProject(p.id) },
                                )
                            }
                        }
                        if (state.archivedProjects.isNotEmpty()) {
                            item(key = "archived") {
                                Text(
                                    stringResource(R.string.project_archived),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
                                )
                            }
                            items(state.archivedProjects, key = { "archived-${it.id}" }) { p ->
                                ListItem(
                                    headlineContent = { Text(p.name, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    leadingContent = { ProjectDot(p.color) },
                                    trailingContent = {
                                        if (p.ownerId == state.userId) {
                                            TextButton(onClick = { vm.archiveProject(p.id, false) }) {
                                                Text(stringResource(R.string.project_unarchive))
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().clickableNoRipple { onOpenProject(p.id) },
                                )
                            }
                        }
                    }
            }
        }
    }

    projectDialog?.let { id ->
        val ctx = state.context
        val project = ctx?.projects?.get(id)
        ProjectEditDialog(
            project = project,
            currentSpaceId = ctx?.projectSpace?.get(id) ?: state.spaceFilter,
            spaces = state.spaces,
            onDismiss = { projectDialog = null },
            onSave = { name, color, spaceId ->
                if (project == null) vm.createProject(name, color, spaceId) else vm.editProject(id, name, color, spaceId)
            },
        )
    }
    confirmDelete?.let { p ->
        ConfirmDialog(
            message = stringResource(R.string.project_confirm_delete, p.name),
            confirm = stringResource(R.string.project_delete),
            onDismiss = { confirmDelete = null },
            onConfirm = { vm.deleteProject(p.id) },
        )
    }
    confirmLeave?.let { p ->
        ConfirmDialog(
            message = stringResource(R.string.project_confirm_leave, p.name),
            confirm = stringResource(R.string.project_leave),
            onDismiss = { confirmLeave = null },
            onConfirm = { vm.leaveProject(p.id) },
        )
    }

    if (quickAdd) {
        QuickAddSheet(
            onDismiss = { quickAdd = false },
            onMessage = { scope.launch { snackbar.showSnackbar(it) } },
        )
    }
}

@Composable
fun TaskSections(
    sections: List<Section>,
    view: View,
    state: HomeState,
    onOpenTask: (String) -> Unit,
    onToggle: (TaskEntity) -> Unit,
    selection: TaskSelection? = null,
) {
    if (sections.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("task-list")) {
        for (section in sections) taskSection(section, view, state, selection.openOrSelect(onOpenTask), onToggle, selection)
    }
}

/** « En retard » coral, « Aujourd'hui » (or today's date in À venir) green. */
private fun sectionColor(key: String): Color =
    when (key) {
        "overdue" -> Overdue
        "today", LocalDate.now(ZoneId.of("Europe/Paris")).toString() -> DueToday
        else -> Mineral.InkMuted
    }

private fun LazyListScope.taskSection(
    section: Section,
    view: View,
    state: HomeState,
    onOpenTask: (String) -> Unit,
    onToggle: (TaskEntity) -> Unit,
    selection: TaskSelection?,
) {
    if (section.title.isNotEmpty()) {
        item(key = "h-${section.key}") {
            Text(
                section.title,
                style = MaterialTheme.typography.titleSmall,
                color = sectionColor(section.key),
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
            )
        }
    }
    for (row in section.rows) {
        item(key = "${section.key}-${row.task.id}") {
            TaskRowItem(
                task = row.task,
                today = state.todayDate,
                projectTitle = if (view == View.PROJECT || view == View.ALL) null else state.projectTitles[row.task.projectId],
                parentTitle = row.parentTitle,
                progress = row.progress,
                onToggle = { onToggle(row.task) },
                onOpen = { onOpenTask(row.task.id) },
                selected = selection?.has(row.task.id) == true,
            )
        }
        for (child in row.children) {
            item(key = "${section.key}-${row.task.id}-${child.id}") {
                TaskRowItem(
                    task = child,
                    today = state.todayDate,
                    projectTitle = null,
                    parentTitle = null,
                    progress = null,
                    onToggle = { onToggle(child) },
                    onOpen = { onOpenTask(child.id) },
                    indent = true,
                    selected = selection?.has(child.id) == true,
                )
            }
        }
    }
}

/** Project screen: manual order, subtasks nested, drag and drop (long press). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectScreen(
    projectId: String,
    onOpenTask: (String) -> Unit,
    onBack: () -> Unit,
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ctx = state.context
    var quickAdd by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val selection = remember { TaskSelection() }
    BackHandler(enabled = selection.active) { selection.clear() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.projectTitles[projectId].orEmpty()) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (!selection.active) {
                        TextButton(onClick = { selection.active = true }, modifier = Modifier.testTag("menu-select")) {
                            Text(stringResource(R.string.select_start))
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selection.active) HomeSelectionBar(selection, state, vm) { scope.launch { snackbar.showSnackbar(it) } }
        },
        floatingActionButton = {
            if (!selection.active) {
                MineralFab(Icons.Default.Add, stringResource(R.string.quick_add), { quickAdd = true })
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            val rows =
                ctx
                    ?.let { TaskViews.build(View.PROJECT, it.copy(spaceFilter = "", projectId = projectId)) }
                    .orEmpty()
                    .flatMap { it.rows }
            ProjectTaskList(rows, state.todayDate, selection.openOrSelect(onOpenTask), vm::toggle, vm::drop, selection)
        }
    }
    if (quickAdd) {
        QuickAddSheet(projectId = projectId, onDismiss = { quickAdd = false }, onMessage = { scope.launch { snackbar.showSnackbar(it) } })
    }
}

/** Value of projectDialog for a creation. */
private const val NEW_PROJECT = ""

@Composable
private fun ProjectDot(color: String) {
    Box(
        Modifier
            .size(10.dp)
            .background(parseColor(color) ?: MaterialTheme.colorScheme.outline, CircleShape),
    )
}

/** In selection mode a tap selects the task instead of opening it. */
fun TaskSelection?.openOrSelect(open: (String) -> Unit): (String) -> Unit = { id -> if (this?.active == true) toggle(id) else open(id) }

/** Selection bar wired to the home view model (any task list screen). */
@Composable
fun HomeSelectionBar(
    selection: TaskSelection,
    state: HomeState,
    vm: HomeViewModel,
    onMessage: (String) -> Unit,
) {
    val dueCounts by vm.dueCounts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SelectionBar(
        selection = selection,
        tasks = state.context?.tasks.orEmpty(),
        projects = state.projectsBySpace.flatMap { it.second },
        projectTitles = state.projectTitles,
        dueCounts = dueCounts,
        onSetDue = vm::bulkSetDue,
        onMove = vm::bulkMove,
        onGroup = { ids, parent, title ->
            vm.groupUnder(ids, parent, title) { onMessage(context.getString(R.string.group_blocked, it)) }
        },
    )
}
