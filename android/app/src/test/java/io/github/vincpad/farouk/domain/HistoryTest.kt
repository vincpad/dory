package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.TaskEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Same cases as web/src/lib/history.spec.ts. */
class HistoryTest {
    private fun task(
        id: String,
        f: TaskEntity.() -> TaskEntity = { this },
    ) = TaskEntity(id = id, projectId = "inbox", title = id).f()

    @Test
    fun doneTasksByLocalDayMostRecentFirst() {
        val tasks =
            listOf(
                task("a") { copy(status = "done", completedAt = "2026-12-19 09:00:00.000Z") },
                // 23:30 UTC on the 18th is the 19th in Paris.
                task("b") { copy(status = "done", completedAt = "2026-12-18 23:30:00.000Z") },
                task("c") { copy(status = "done", completedAt = "2026-12-18 10:00:00.000Z") },
                task("open"),
                task("gone") { copy(status = "done", completedAt = "2026-12-19 08:00:00.000Z", deletedAt = "x") },
                task("other") { copy(status = "done", completedAt = "2026-12-19 08:00:00.000Z", projectId = "pro") },
            )
        val days = History.doneDays(tasks) { it.projectId == "inbox" }
        assertEquals(
            listOf(LocalDate.parse("2026-12-19") to listOf("a", "b"), LocalDate.parse("2026-12-18") to listOf("c")),
            days.map { d -> d.date to d.tasks.map { it.id } },
        )
    }

    @Test
    fun trashRestoresATaskWithTheSubtasksDeletedWithIt() {
        val parent = task("P") { copy(deletedAt = "2026-12-19 10:00:00.000Z") }
        val sub = task("S") { copy(parentId = "P", deletedAt = "2026-12-19 10:00:00.000Z") }
        val earlier = task("E") { copy(parentId = "P", deletedAt = "2026-12-18 10:00:00.000Z") }
        val lone = task("L") { copy(parentId = "live", deletedAt = "2026-12-17 10:00:00.000Z") }
        val items = History.trashItems(listOf(lone, sub, parent, earlier))
        assertEquals(
            listOf("P" to listOf("S"), "E" to emptyList(), "L" to emptyList()),
            items.map { i -> i.task.id to i.children.map { it.id } },
        )
        // E was deleted before its parent: restoring it brings the parent back too.
        assertEquals(listOf("P", "E"), items[1].restoreSet.map { it.id })
        assertEquals(listOf("P", "S"), items[0].restoreSet.map { it.id })
    }

    @Test
    fun sizesInFrench() {
        assertEquals("0 o", History.formatBytes(0))
        assertEquals("512 o", History.formatBytes(512))
        assertEquals("1,5 Ko", History.formatBytes(1536))
        assertEquals("3,4 Mo", History.formatBytes((3.4 * 1024 * 1024).toLong()))
    }

    @Test
    fun `day titles name today and yesterday`() {
        val today = LocalDate.of(2026, 12, 22)
        assertEquals("Aujourd'hui · mardi 22 décembre 2026", History.dayTitle(today, today))
        assertEquals("Hier · lundi 21 décembre 2026", History.dayTitle(today.minusDays(1), today))
        assertEquals("Samedi 19 décembre 2026", History.dayTitle(today.minusDays(3), today))
    }
}
