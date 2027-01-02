package io.github.vincpad.farouk.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.data.remote.ApiException
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.data.sync.SyncEngine
import io.github.vincpad.farouk.data.sync.SyncResult
import io.github.vincpad.farouk.domain.DoneDay
import io.github.vincpad.farouk.domain.History
import io.github.vincpad.farouk.domain.TrashItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import javax.inject.Inject

/** Server count and size of the trash; null while unknown (offline). */
data class TrashStats(
    val count: Long,
    val bytes: Long,
)

/** « Terminées » and « Corbeille ». */
@HiltViewModel
class HistoryViewModel
    @Inject
    constructor(
        db: AppDatabase,
        private val repo: TaskRepository,
        private val api: PocketBase,
        private val engine: SyncEngine,
        session: SessionStore,
    ) : ViewModel() {
        private val refs = db.refs()

        /** Project titles, for the row meta and to know if a restore is possible. */
        val projectTitles: StateFlow<Map<String, String>> =
            refs
                .observeProjects()
                .map { list -> list.filter { it.deletedAt.isEmpty() }.associate { it.id to it.name } }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

        /** Same space filter as the home lists. */
        val done: StateFlow<List<DoneDay>> =
            combine(repo.observeTasks(), refs.observeMembers(), session.session, session.spaceFilter) { tasks, members, s, filter ->
                val spaceOf = members.filter { it.userId == s.userId }.associate { it.projectId to it.spaceId }
                History.doneDays(tasks) { filter.isEmpty() || spaceOf[it.projectId] == filter }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        val trash: StateFlow<List<TrashItem>> =
            repo
                .observeDeleted()
                .map(History::trashItems)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        private val _stats = MutableStateFlow<TrashStats?>(null)
        val stats: StateFlow<TrashStats?> = _stats

        /** Asks the server for the trash size (null when offline). */
        fun loadStats() =
            viewModelScope.launch {
                _stats.value =
                    try {
                        // Local deletions first, so the server counts them.
                        engine.sync()
                        api.trashStats().let { TrashStats(it["count"]!!.jsonPrimitive.long, it["bytes"]!!.jsonPrimitive.long) }
                    } catch (_: ApiException) {
                        null
                    }
            }

        fun reopen(task: TaskEntity) = viewModelScope.launch { repo.toggleComplete(task.id) }

        fun restore(item: TrashItem) =
            viewModelScope.launch {
                repo.restore(item)
                loadStats()
            }

        /** [onDone] gets false when the server could not be reached. */
        fun emptyTrash(onDone: (Boolean) -> Unit) =
            viewModelScope.launch {
                val ok =
                    try {
                        engine.sync() == SyncResult.OK &&
                            run {
                                api.emptyTrash()
                                repo.purgeDeleted()
                                true
                            }
                    } catch (_: ApiException) {
                        false
                    }
                if (ok) _stats.value = TrashStats(0, 0)
                onDone(ok)
            }
    }
