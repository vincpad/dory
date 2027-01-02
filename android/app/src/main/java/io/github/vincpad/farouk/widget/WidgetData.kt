package io.github.vincpad.farouk.widget

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.domain.ViewContext
import io.github.vincpad.farouk.domain.WidgetModel
import io.github.vincpad.farouk.domain.WidgetTasks
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** What the widget shows. */
sealed interface WidgetState {
    data object Loading : WidgetState

    data object LoggedOut : WidgetState

    data class Ready(
        val model: WidgetModel,
    ) : WidgetState
}

/** Local data behind the widget, as a flow: the widget follows Room live. */
sealed interface WidgetSource {
    data object Loading : WidgetSource

    data object LoggedOut : WidgetSource

    data class Data(
        val ctx: ViewContext,
    ) : WidgetSource
}

class WidgetData
    @Inject
    constructor(
        private val db: AppDatabase,
        private val session: SessionStore,
        private val clock: Clock,
    ) {
        fun sources(): Flow<WidgetSource> {
            val refs = db.refs()
            return combine(
                db.tasks().observeAll(),
                refs.observeProjects(),
                refs.observeMembers(),
                refs.observeSpaces(),
                session.session,
            ) { tasks, projects, members, spaces, s ->
                if (!s.loggedIn) {
                    WidgetSource.LoggedOut
                } else {
                    WidgetSource.Data(
                        ViewContext(
                            today = today(),
                            tasks = tasks,
                            projects = projects.associateBy { it.id },
                            projectSpace = members.filter { it.userId == s.userId }.associate { it.projectId to it.spaceId },
                            spaceNames = spaces.associate { it.id to it.name },
                            spaceOrder = spaces.map { it.id },
                        ),
                    )
                }
            }
        }

        /** « Aujourd'hui » at render time (the widget is refreshed at midnight). */
        fun today(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("Europe/Paris")))

        companion object {
            fun state(
                source: WidgetSource,
                space: String,
                today: LocalDate,
            ): WidgetState =
                when (source) {
                    WidgetSource.Loading -> WidgetState.Loading
                    WidgetSource.LoggedOut -> WidgetState.LoggedOut
                    is WidgetSource.Data ->
                        WidgetState.Ready(
                            // A deleted space falls back to every space.
                            WidgetTasks.build(
                                source.ctx.copy(
                                    today = today,
                                    spaceFilter = space.takeIf { it in source.ctx.spaceNames }.orEmpty(),
                                ),
                            ),
                        )
                }
        }
    }

/** Hilt access for the widget, its actions and receivers (not Android entry points). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetData(): WidgetData

    fun tasks(): TaskRepository

    fun database(): AppDatabase
}
