package io.github.vincpad.farouk.domain

import java.time.LocalDate

/** One line of the home screen widget. */
data class WidgetItem(
    val id: String,
    val title: String,
    /** « Aujourd'hui 09:00 », « Demain », « lun. 21 déc. » */
    val due: String,
    val overdue: Boolean,
    val priority: Int,
    /** Due today (shown in green, like the app). */
    val today: Boolean = false,
)

data class WidgetModel(
    val items: List<WidgetItem>,
    /** Overdue + due today (the small widget shows only this count). */
    val todayCount: Int,
    /** Title: the chosen space, or « Toutes » for every space. */
    val title: String,
)

/**
 * Widget content (docs/SPECS.md § Widget Android): open dated tasks, overdue
 * and today first in the Aujourd'hui order, then the upcoming ones by date.
 */
object WidgetTasks {
    const val LIMIT = 10
    const val ALL_SPACES_TITLE = "Toutes"

    fun build(
        ctx: ViewContext,
        limit: Int = LIMIT,
    ): WidgetModel {
        val today = TaskViews.build(View.TODAY, ctx).flatMap { it.rows }
        val upcoming = TaskViews.build(View.UPCOMING, ctx).flatMap { it.rows }
        val items =
            (today + upcoming).take(limit).map { row ->
                val task = row.task
                val date = LocalDate.parse(task.dueDate)
                WidgetItem(
                    id = task.id,
                    title = row.parentTitle?.let { "$it › ${task.title}" } ?: task.title,
                    due = TaskViews.formatDue(date, ctx.today) + if (task.dueTime.isNotEmpty()) " ${task.dueTime}" else "",
                    overdue = date.isBefore(ctx.today),
                    priority = task.priority,
                    today = date == ctx.today,
                )
            }
        val title = ctx.spaceNames[ctx.spaceFilter]?.takeIf { ctx.spaceFilter.isNotEmpty() } ?: ALL_SPACES_TITLE
        return WidgetModel(items, today.size, title)
    }
}
