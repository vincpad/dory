package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Views of the app, same rules as web/src/lib/views.ts (docs/SPECS.md § Tri). */
enum class View { TODAY, UPCOMING, ALL, PROJECT }

data class Progress(
    val done: Int,
    val total: Int,
)

data class TaskRow(
    val task: TaskEntity,
    /** Subtasks (project and all views), manual order. */
    val children: List<TaskEntity> = emptyList(),
    /** Parent title when a dated subtask is listed on its own. */
    val parentTitle: String? = null,
    val progress: Progress? = null,
)

data class Section(
    val key: String,
    val title: String,
    val rows: List<TaskRow>,
)

data class ViewContext(
    val today: LocalDate,
    val tasks: List<TaskEntity>,
    val projects: Map<String, ProjectEntity>,
    /** Project id -> space id for the current user. */
    val projectSpace: Map<String, String>,
    val spaceNames: Map<String, String>,
    /** Space ids in display order. */
    val spaceOrder: List<String>,
    /** "" = every space. */
    val spaceFilter: String = "",
    val projectId: String = "",
)

object TaskViews {
    private val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
    private val shortFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH)

    private val byManual = compareBy<TaskEntity>({ it.position }, { it.id })

    /**
     * Today's order: overdue first (oldest first), then tasks with a time in
     * chronological order, then untimed tasks by priority P1 → P4, manual
     * order last.
     */
    fun compareDefault(today: LocalDate): Comparator<TaskEntity> {
        val todayStr = today.toString()
        return Comparator { a, b ->
            val oa = a.dueDate.isNotEmpty() && a.dueDate < todayStr
            val ob = b.dueDate.isNotEmpty() && b.dueDate < todayStr
            when {
                oa != ob -> if (oa) -1 else 1
                oa && a.dueDate != b.dueDate -> a.dueDate.compareTo(b.dueDate)
                a.dueTime.isNotEmpty() != b.dueTime.isNotEmpty() -> if (a.dueTime.isNotEmpty()) -1 else 1
                a.dueTime.isNotEmpty() && a.dueTime != b.dueTime -> a.dueTime.compareTo(b.dueTime)
                a.priority != b.priority -> a.priority - b.priority
                else -> byManual.compare(a, b)
            }
        }
    }

    fun progressByParent(tasks: List<TaskEntity>): Map<String, Progress> =
        tasks
            .filter { it.parentId.isNotEmpty() && it.deletedAt.isEmpty() }
            .groupBy { it.parentId }
            .mapValues { (_, children) -> Progress(children.count { it.status == "done" }, children.size) }

    fun build(
        view: View,
        ctx: ViewContext,
    ): List<Section> {
        val todayStr = ctx.today.toString()
        val visible =
            ctx.tasks.filter {
                it.deletedAt.isEmpty() &&
                    it.status != "done" &&
                    (ctx.spaceFilter.isEmpty() || ctx.projectSpace[it.projectId] == ctx.spaceFilter) &&
                    // An archived project keeps its tasks out of every view but its own.
                    (view == View.PROJECT || ctx.projects[it.projectId]?.archived != true)
            }
        val selected =
            when (view) {
                View.TODAY -> visible.filter { it.dueDate.isNotEmpty() && it.dueDate <= todayStr }
                View.UPCOMING -> visible.filter { it.dueDate > todayStr }
                View.ALL -> visible.filter { it.parentId.isEmpty() }
                View.PROJECT -> visible.filter { it.projectId == ctx.projectId && it.parentId.isEmpty() }
            }
        val nested = view == View.ALL || view == View.PROJECT
        val progress = progressByParent(ctx.tasks)
        val titles = ctx.tasks.associate { it.id to it.title }
        val children =
            if (nested) {
                ctx.tasks
                    .filter { it.parentId.isNotEmpty() && it.deletedAt.isEmpty() }
                    .groupBy { it.parentId }
                    .mapValues { (_, list) -> list.sortedWith(byManual) }
            } else {
                emptyMap()
            }

        fun row(t: TaskEntity) =
            TaskRow(
                task = t,
                children = children[t.id].orEmpty(),
                parentTitle = if (!nested && t.parentId.isNotEmpty()) titles[t.parentId] else null,
                progress = progress[t.id],
            )

        val byDefault = compareDefault(ctx.today)
        return when (view) {
            View.TODAY -> {
                val sorted = selected.sortedWith(byDefault)
                val (overdue, current) = sorted.partition { it.dueDate < todayStr }
                listOfNotNull(
                    overdue.takeIf { it.isNotEmpty() }?.let { Section("overdue", "En retard", it.map(::row)) },
                    current.takeIf { it.isNotEmpty() }?.let { Section("today", "Aujourd'hui", it.map(::row)) },
                )
            }
            View.UPCOMING ->
                selected
                    .groupBy { it.dueDate }
                    .toSortedMap()
                    .map { (day, list) -> Section(day, dayHeading(LocalDate.parse(day), ctx.today), list.sortedWith(byDefault).map(::row)) }
            View.ALL ->
                selected
                    .groupBy { it.projectId }
                    .entries
                    .sortedWith(compareBy({ projectRank(ctx, it.key) }, { projectTitle(ctx, it.key) }))
                    .map { (projectId, list) -> Section(projectId, projectTitle(ctx, projectId), list.sortedWith(byManual).map(::row)) }
            View.PROJECT ->
                if (selected.isEmpty()) emptyList() else listOf(Section(ctx.projectId, "", selected.sortedWith(byManual).map(::row)))
        }
    }

    private fun projectRank(
        ctx: ViewContext,
        projectId: String,
    ): String {
        val space = ctx.spaceOrder.indexOf(ctx.projectSpace[projectId]).let { if (it < 0) 999 else it }
        val project = ctx.projects[projectId]
        return "%03d|%s|%s".format(space, if (project?.isInbox == true) "0" else "1", project?.position.orEmpty())
    }

    fun projectTitle(
        ctx: ViewContext,
        projectId: String,
    ): String {
        val project = ctx.projects[projectId] ?: return "Inconnu"
        if (!project.isInbox) return project.name
        return "${project.name} · ${ctx.spaceNames[ctx.projectSpace[projectId]].orEmpty()}"
    }

    /** « Aujourd'hui », « Demain », « Hier » or « lun. 21 déc. ». */
    fun formatDue(
        date: LocalDate,
        today: LocalDate,
    ): String =
        when (date) {
            today -> "Aujourd'hui"
            today.plusDays(1) -> "Demain"
            today.minusDays(1) -> "Hier"
            else -> date.format(shortFormat)
        }

    fun dayHeading(
        date: LocalDate,
        today: LocalDate,
    ): String {
        val long = date.format(dayFormat).replaceFirstChar { it.titlecase(Locale.FRENCH) }
        return when (date) {
            today -> "Aujourd'hui · $long"
            today.plusDays(1) -> "Demain · $long"
            else -> long
        }
    }
}
