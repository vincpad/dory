package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Same cases as web/src/lib/views.spec.ts. */
class TaskViewsTest {
    private val today = LocalDate.parse("2026-12-19")
    private var seq = 0

    private fun task(
        title: String,
        f: TaskEntity.() -> TaskEntity = { this },
    ) = TaskEntity(id = "t%03d".format(++seq), projectId = "inbox", title = title, position = "a0").f()

    private fun ctx(
        tasks: List<TaskEntity>,
        spaceFilter: String = "",
        projectId: String = "",
        archived: Set<String> = emptySet(),
    ) = ViewContext(
        today = today,
        tasks = tasks,
        projects =
            mapOf(
                "inbox" to ProjectEntity(id = "inbox", name = "Boîte de réception", isInbox = true, position = "a0"),
                "home" to ProjectEntity(id = "home", name = "Maison", position = "a1"),
                "work" to ProjectEntity(id = "work", name = "Client", position = "a1"),
            ).mapValues { (id, p) -> p.copy(archived = id in archived) },
        projectSpace = mapOf("inbox" to "perso", "home" to "perso", "work" to "pro"),
        spaceNames = mapOf("pro" to "Pro", "perso" to "Perso"),
        spaceOrder = listOf("pro", "perso"),
        spaceFilter = spaceFilter,
        projectId = projectId,
    )

    private fun titles(s: Section) = s.rows.map { it.task.title }

    @Test
    fun todayOrder() {
        val tasks =
            listOf(
                task("untimed P4 b") { copy(dueDate = "2026-12-19", position = "a2") },
                task("timed 14:00") { copy(dueDate = "2026-12-19", dueTime = "14:00") },
                task("overdue recent") { copy(dueDate = "2026-12-18", priority = 1) },
                task("untimed P1") { copy(dueDate = "2026-12-19", priority = 1) },
                task("timed 09:30") { copy(dueDate = "2026-12-19", dueTime = "09:30") },
                task("untimed P4 a") { copy(dueDate = "2026-12-19", position = "a1") },
                task("overdue old") { copy(dueDate = "2026-12-10") },
                task("tomorrow") { copy(dueDate = "2026-12-20") },
                task("no date"),
                task("done") { copy(dueDate = "2026-12-19", status = "done") },
                task("deleted") { copy(dueDate = "2026-12-19", deletedAt = "x") },
            )
        val sections = TaskViews.build(View.TODAY, ctx(tasks))
        assertEquals(listOf("En retard", "Aujourd'hui"), sections.map { it.title })
        assertEquals(listOf("overdue old", "overdue recent"), titles(sections[0]))
        assertEquals(listOf("timed 09:30", "timed 14:00", "untimed P1", "untimed P4 a", "untimed P4 b"), titles(sections[1]))
    }

    @Test
    fun archivedProjectOnlyInItsOwnView() {
        val tasks =
            listOf(
                task("archived") { copy(projectId = "home", dueDate = "2026-12-19") },
                task("live") { copy(projectId = "work", dueDate = "2026-12-19") },
            )
        val archived = setOf("home")
        assertEquals(listOf("live"), titles(TaskViews.build(View.TODAY, ctx(tasks, archived = archived))[0]))
        assertEquals(listOf("live"), TaskViews.build(View.ALL, ctx(tasks, archived = archived)).flatMap { titles(it) })
        assertEquals(
            listOf("archived"),
            titles(TaskViews.build(View.PROJECT, ctx(tasks, projectId = "home", archived = archived))[0]),
        )
    }

    @Test
    fun datedSubtaskShownWithItsParent() {
        val parent = task("Courses")
        val sub = task("Pain") { copy(parentId = parent.id, dueDate = "2026-12-19") }
        val rows = TaskViews.build(View.TODAY, ctx(listOf(parent, sub)))[0].rows
        assertEquals(1, rows.size)
        assertEquals("Courses", rows[0].parentTitle)
    }

    @Test
    fun spaceFilter() {
        val tasks =
            listOf(
                task("perso") { copy(dueDate = "2026-12-19", projectId = "home") },
                task("pro") { copy(dueDate = "2026-12-19", projectId = "work") },
            )
        assertEquals(listOf("pro"), titles(TaskViews.build(View.TODAY, ctx(tasks, spaceFilter = "pro"))[0]))
    }

    @Test
    fun upcomingGroupedByDay() {
        val tasks =
            listOf(
                task("d2") { copy(dueDate = "2026-12-21") },
                task("d1 P2") { copy(dueDate = "2026-12-20", priority = 2) },
                task("d1 08:00") { copy(dueDate = "2026-12-20", dueTime = "08:00") },
                task("today") { copy(dueDate = "2026-12-19") },
            )
        val sections = TaskViews.build(View.UPCOMING, ctx(tasks))
        assertEquals(listOf("Demain · Dimanche 20 décembre", "Lundi 21 décembre"), sections.map { it.title })
        assertEquals(listOf("d1 08:00", "d1 P2"), titles(sections[0]))
    }

    @Test
    fun projectNestsSubtasksWithProgress() {
        val p1 = task("second") { copy(projectId = "home", position = "a1") }
        val p2 = task("first") { copy(projectId = "home", position = "a0V") }
        val subs =
            listOf(
                task("s2") { copy(projectId = "home", parentId = p1.id, position = "a1") },
                task("s1") { copy(projectId = "home", parentId = p1.id, position = "a0", status = "done") },
            )
        val section = TaskViews.build(View.PROJECT, ctx(listOf(p1, p2) + subs, projectId = "home"))[0]
        assertEquals(listOf("first", "second"), titles(section))
        assertEquals(listOf("s1", "s2"), section.rows[1].children.map { it.title })
        assertEquals(Progress(1, 2), section.rows[1].progress)
    }

    @Test
    fun allTasksByProjectInSpaceOrder() {
        val tasks =
            listOf(
                task("perso inbox"),
                task("maison") { copy(projectId = "home") },
                task("client") { copy(projectId = "work", dueDate = "2027-01-15") },
            )
        val sections = TaskViews.build(View.ALL, ctx(tasks))
        assertEquals(listOf("Client", "Boîte de réception · Perso", "Maison"), sections.map { it.title })
    }

    @Test
    fun formatDue() {
        assertEquals("Aujourd'hui", TaskViews.formatDue(today, today))
        assertEquals("Demain", TaskViews.formatDue(today.plusDays(1), today))
        assertEquals("mar. 22 déc.", TaskViews.formatDue(LocalDate.parse("2026-12-22"), today))
    }
}
