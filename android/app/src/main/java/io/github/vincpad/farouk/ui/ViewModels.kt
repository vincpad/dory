package io.github.vincpad.farouk.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.SpaceEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.data.remote.ApiException
import io.github.vincpad.farouk.data.remote.Draft
import io.github.vincpad.farouk.data.remote.ParseResponse
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.AuthRepository
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.data.sync.SyncScheduler
import io.github.vincpad.farouk.domain.Section
import io.github.vincpad.farouk.domain.TaskViews
import io.github.vincpad.farouk.domain.View
import io.github.vincpad.farouk.domain.ViewContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject

// --- Session -------------------------------------------------------------

@HiltViewModel
class AppViewModel
    @Inject
    constructor(
        private val auth: AuthRepository,
    ) : ViewModel() {
        /** null while loading, then whether a session exists. */
        val loggedIn: StateFlow<Boolean?> =
            auth.sessions.map { it.loggedIn }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

        val error = MutableStateFlow<String?>(null)
        val busy = MutableStateFlow(false)

        val serverUrl: StateFlow<String> =
            auth.sessions.map { it.serverUrl }.stateIn(viewModelScope, SharingStarted.Eagerly, "")

        fun syncNow() = auth.syncNow()

        init {
            viewModelScope.launch { auth.resume() }
        }

        fun login(
            server: String,
            email: String,
            password: String,
            messages: (ApiException) -> String,
        ) = viewModelScope.launch {
            busy.value = true
            error.value = null
            try {
                auth.login(server, email, password)
            } catch (e: ApiException) {
                error.value = messages(e)
            } finally {
                busy.value = false
            }
        }

        fun logout() = viewModelScope.launch { auth.logout() }
    }

// --- Home: Today / Upcoming / All / Projects --------------------------------

data class HomeState(
    val today: List<Section> = emptyList(),
    val upcoming: List<Section> = emptyList(),
    val all: List<Section> = emptyList(),
    val spaces: List<SpaceEntity> = emptyList(),
    val projectsBySpace: List<Pair<SpaceEntity, List<ProjectEntity>>> = emptyList(),
    val archivedProjects: List<ProjectEntity> = emptyList(),
    val userId: String = "",
    val spaceFilter: String = "",
    val todayDate: LocalDate = LocalDate.now(),
    val projectTitles: Map<String, String> = emptyMap(),
    val context: ViewContext? = null,
)

@HiltViewModel
class HomeViewModel
    @Inject
    constructor(
        db: AppDatabase,
        private val repo: TaskRepository,
        private val session: SessionStore,
        private val scheduler: SyncScheduler,
        workManager: WorkManager,
        clock: Clock,
        val reminders: io.github.vincpad.farouk.notify.ReminderScheduler,
        val push: io.github.vincpad.farouk.push.PushRegistrar,
        private val projects: io.github.vincpad.farouk.data.repo.ProjectRepository,
    ) : ViewModel() {
        private val refs = db.refs()

        /** Today's date, refreshed every minute (midnight rollover). */
        private val today =
            flow {
                while (true) {
                    emit(LocalDate.now(clock.withZone(ZoneId.of("Europe/Paris"))))
                    delay(60_000)
                }
            }

        private val contextFlow =
            combine(repo.observeTasks(), refs.observeProjects(), refs.observeMembers(), refs.observeSpaces(), session.session) {
                tasks,
                projects,
                members,
                spaces,
                s,
                ->
                ViewContext(
                    today = LocalDate.now(),
                    tasks = tasks,
                    projects = projects.associateBy { it.id },
                    projectSpace = members.filter { it.userId == s.userId }.associate { it.projectId to it.spaceId },
                    spaceNames = spaces.associate { it.id to it.name },
                    spaceOrder = spaces.map { it.id },
                ) to (spaces to s.userId)
            }

        val state: StateFlow<HomeState> =
            combine(contextFlow, session.spaceFilter, today) { (base, spacesAndUser), filter, day ->
                val (spaces, userId) = spacesAndUser
                val ctx = base.copy(today = day, spaceFilter = filter)
                val myProjects =
                    ctx.projects.values
                        .filter { !it.archived && it.id in ctx.projectSpace }
                        .filter { filter.isEmpty() || ctx.projectSpace[it.id] == filter }
                HomeState(
                    today = TaskViews.build(View.TODAY, ctx),
                    upcoming = TaskViews.build(View.UPCOMING, ctx),
                    all = TaskViews.build(View.ALL, ctx),
                    spaces = spaces,
                    projectsBySpace =
                        spaces
                            .map { space ->
                                space to
                                    myProjects
                                        .filter { ctx.projectSpace[it.id] == space.id }
                                        .sortedWith(compareBy({ !it.isInbox }, { it.position }, { it.name }))
                            }.filter { it.second.isNotEmpty() },
                    archivedProjects =
                        ctx.projects.values
                            .filter { it.archived && it.id in ctx.projectSpace }
                            .sortedBy { it.name },
                    userId = userId,
                    spaceFilter = filter,
                    todayDate = day,
                    projectTitles = ctx.projects.keys.associateWith { TaskViews.projectTitle(ctx, it) },
                    context = ctx,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

        fun createProject(
            name: String,
            color: String,
            spaceId: String,
        ) = viewModelScope.launch { projects.create(name, color, spaceId) }

        fun editProject(
            id: String,
            name: String,
            color: String,
            spaceId: String,
        ) = viewModelScope.launch {
            projects.update(id, name = name, color = color)
            projects.moveToSpace(id, spaceId)
        }

        fun archiveProject(
            id: String,
            archived: Boolean,
        ) = viewModelScope.launch { projects.update(id, archived = archived) }

        fun deleteProject(id: String) = viewModelScope.launch { projects.delete(id) }

        fun leaveProject(id: String) = viewModelScope.launch { projects.leave(id) }

        val syncing: StateFlow<Boolean> =
            workManager
                .getWorkInfosForUniqueWorkFlow(SyncScheduler.NOW)
                .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

        val pending: StateFlow<Int> =
            db.sync().observePendingCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

        fun toggle(task: TaskEntity) = viewModelScope.launch { repo.toggleComplete(task.id) }

        fun setSpaceFilter(id: String) = viewModelScope.launch { session.setSpaceFilter(id) }

        fun refresh() = scheduler.syncNow()

        val dueCounts = repo.observeDueCounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

        fun bulkSetDue(
            ids: List<String>,
            due: io.github.vincpad.farouk.domain.Due,
        ) = viewModelScope.launch { repo.bulkSetDue(ids, due) }

        fun bulkMove(
            ids: List<String>,
            projectId: String,
        ) = viewModelScope.launch { repo.bulkMove(ids, projectId) }

        /** [onBlocked]: titles of the tasks left in place (they have subtasks). */
        fun groupUnder(
            ids: List<String>,
            parentId: String,
            newTitle: String,
            onBlocked: (String) -> Unit,
        ) = viewModelScope.launch {
            val blocked = repo.groupUnder(ids, parentId, newTitle)
            if (blocked.isNotEmpty()) onBlocked(blocked.joinToString { "« ${it.title} »" })
        }

        /** Drag and drop in a project: new parent and place. */
        fun drop(
            taskId: String,
            drop: io.github.vincpad.farouk.domain.Drop,
        ) = viewModelScope.launch { repo.moveTo(taskId, drop.parentId, drop.before, drop.after) }

        /** Moves a task one step up or down among its siblings (manual order). */
        fun move(
            task: TaskEntity,
            siblings: List<TaskEntity>,
            up: Boolean,
        ) = viewModelScope.launch {
            val i = siblings.indexOfFirst { it.id == task.id }
            if (i < 0) return@launch
            val others = siblings.filter { it.id != task.id }
            val target = if (up) i - 1 else i + 1
            if (target < 0 || target > others.size) return@launch
            val before = others.getOrNull(target - 1)?.position
            val after = others.getOrNull(target)?.position
            repo.move(task.id, before, after)
        }
    }

// --- Task detail -------------------------------------------------------------

@HiltViewModel
class TaskDetailViewModel
    @Inject
    constructor(
        savedState: SavedStateHandle,
        db: AppDatabase,
        private val repo: TaskRepository,
        val photoLoader: io.github.vincpad.farouk.photos.PhotoLoader,
    ) : ViewModel() {
        val id: String = checkNotNull(savedState["id"])
        val task = repo.observeTask(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
        val children =
            repo
                .observeTasks()
                .map { all -> all.filter { it.parentId == id }.sortedWith(compareBy({ it.position }, { it.id })) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
        val projects = db.refs().observeProjects().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        fun update(change: (TaskEntity) -> TaskEntity) = viewModelScope.launch { repo.update(id, change) }

        fun toggle(taskId: String) = viewModelScope.launch { repo.toggleComplete(taskId) }

        val dueCounts = repo.observeDueCounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

        /** Photos taken here, waiting for the next sync. */
        val pendingPhotos =
            repo.observePendingPhotos(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        /** Shrinks and turns the image upright off the main thread, then queues it. */
        fun addPhoto(
            context: android.content.Context,
            source: android.net.Uri,
            onFailed: () -> Unit,
            deleteSource: java.io.File? = null,
        ) = viewModelScope.launch {
            val file =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        io.github.vincpad.farouk.photos.Photos
                            .prepare(context, source)
                    }.getOrNull()
                        .also { deleteSource?.delete() }
                }
            if (file == null) onFailed() else repo.addPhoto(id, file)
        }

        fun removePhoto(name: String) = viewModelScope.launch { repo.removePhoto(id, name) }

        fun removePendingPhoto(change: io.github.vincpad.farouk.data.local.PendingChange) =
            viewModelScope.launch { repo.removePendingPhoto(change) }

        fun setDue(due: io.github.vincpad.farouk.domain.Due) =
            update {
                it.copy(
                    dueDate = due.date?.toString().orEmpty(),
                    dueTime = if (due.date == null) "" else due.time,
                    rrule = if (due.date == null) "" else due.rrule,
                )
            }

        fun addSubtask(title: String) =
            viewModelScope.launch {
                val parent = task.value ?: return@launch
                repo.create(TaskEntity(id = "", projectId = parent.projectId, parentId = parent.id, title = title.trim()))
            }

        fun delete(done: () -> Unit) =
            viewModelScope.launch {
                repo.delete(id)
                done()
            }
    }

// --- Quick add (text, /api/parse) ------------------------------------------

sealed interface QuickAddState {
    data object Idle : QuickAddState

    data object Analyzing : QuickAddState

    data class Preview(
        val draft: Draft,
        val raw: String,
        val simulated: Boolean,
    ) : QuickAddState
}

@HiltViewModel
class QuickAddViewModel
    @Inject
    constructor(
        private val api: PocketBase,
        private val repo: TaskRepository,
        private val clock: Clock,
        db: AppDatabase,
    ) : ViewModel() {
        val state = MutableStateFlow<QuickAddState>(QuickAddState.Idle)

        val dueCounts = repo.observeDueCounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

        /** Projects a task can be filed into, the inboxes first. */
        val projects =
            db
                .refs()
                .observeProjects()
                .map { all ->
                    all
                        .filter { !it.archived && it.deletedAt.isEmpty() }
                        .sortedWith(compareBy({ !it.isInbox }, { it.position }, { it.name }))
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        /** Inbox of the default space: the project when none is chosen. */
        val inboxId = MutableStateFlow("")

        init {
            viewModelScope.launch { inboxId.value = repo.defaultInboxId() }
        }

        /** Saves the text as typed, without the LLM. */
        fun createDirect(
            title: String,
            projectId: String,
            due: io.github.vincpad.farouk.domain.Due,
            priority: Int,
            onSaved: (String) -> Unit,
        ) = viewModelScope.launch {
            if (title.isBlank()) return@launch
            val draft =
                Draft(
                    title = title.trim(),
                    projectId = projectId,
                    dueDate = due.date?.toString().orEmpty(),
                    dueTime = if (due.date == null) "" else due.time,
                    rrule = if (due.date == null) "" else due.rrule,
                    priority = priority,
                )
            val task = repo.createFromDraft(draft, rawText = "")
            onSaved(task.title)
        }

        /** Parses [text]; offline or provider failure saves it as to_parse. */
        fun analyze(
            text: String,
            onSavedRaw: () -> Unit,
            fill: (Draft) -> Draft = { it },
        ) = viewModelScope.launch {
            if (text.isBlank()) return@launch
            state.value = QuickAddState.Analyzing
            val now = ZonedDateTime.now(clock).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val response =
                try {
                    api.json.decodeFromJsonElement(ParseResponse.serializer(), api.parse(text.trim(), now, "Europe/Paris"))
                } catch (_: ApiException) {
                    null
                }
            val draft = response?.draft
            if (response?.status == "ok" && draft != null) {
                state.value = QuickAddState.Preview(fill(draft), text.trim(), response.provider == "fake")
            } else {
                repo.createToParse(text.trim())
                state.value = QuickAddState.Idle
                onSavedRaw()
            }
        }

        fun edit(change: (Draft) -> Draft) {
            val s = state.value as? QuickAddState.Preview ?: return
            state.value = s.copy(draft = change(s.draft))
        }

        fun save(onSaved: (String) -> Unit) =
            viewModelScope.launch {
                val s = state.value as? QuickAddState.Preview ?: return@launch
                val task = repo.createFromDraft(s.draft, s.raw)
                state.value = QuickAddState.Idle
                onSaved(task.title)
            }

        fun reset() {
            state.value = QuickAddState.Idle
        }
    }
