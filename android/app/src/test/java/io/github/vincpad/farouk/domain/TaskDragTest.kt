package io.github.vincpad.farouk.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TaskDragTest {
    // A (a1) with subtasks A1 (a1), A2 (a2); B (a2); C (a3)
    private val rows =
        listOf(
            FlatRow("A", "", "a1", hasChildren = true),
            FlatRow("A1", "A", "a1"),
            FlatRow("A2", "A", "a2"),
            FlatRow("B", "", "a2"),
            FlatRow("C", "", "a3"),
        )

    @Test
    fun reorderAtTheTopLevel() {
        // C dropped first (slot 0 among A, A1, A2, B).
        assertEquals(Drop("", null, "a1"), TaskDrag.drop(rows, "C", 0, asSubtask = false))
        // B dropped after C (end of the list).
        assertEquals(Drop("", "a3", null), TaskDrag.drop(rows, "B", 4, asSubtask = false))
        // Dropped between A's subtasks at the top level: after A's block.
        assertEquals(Drop("", "a1", "a2"), TaskDrag.drop(rows, "C", 2, asSubtask = false))
    }

    @Test
    fun nestUnderTheTaskAbove() {
        // B dragged right right under C's line? B after C as subtask of C.
        assertEquals(Drop("C", null, null), TaskDrag.drop(rows, "B", 4, asSubtask = true))
        // C dragged right just under A: first subtask of A.
        assertEquals(Drop("A", null, "a1"), TaskDrag.drop(rows, "C", 1, asSubtask = true))
        // C dragged right between A1 and A2: between them.
        assertEquals(Drop("A", "a1", "a2"), TaskDrag.drop(rows, "C", 2, asSubtask = true))
    }

    @Test
    fun outdentASubtask() {
        // A2 dragged left where it is: becomes a top-level task right after A.
        assertEquals(Drop("", "a1", "a2"), TaskDrag.drop(rows, "A2", 2, asSubtask = false))
    }

    @Test
    fun oneLevelOnlyAndNoOps() {
        // A has subtasks: it stays at the top level even when dragged right.
        assertEquals(Drop("", "a2", "a3"), TaskDrag.drop(rows, "A", 1, asSubtask = true))
        // Nothing above: cannot nest.
        assertEquals(Drop("", null, "a1"), TaskDrag.drop(rows, "B", 0, asSubtask = true))
        // Dropped back in place.
        assertNull(TaskDrag.drop(rows, "B", 3, asSubtask = false))
        assertNull(TaskDrag.drop(rows, "A2", 2, asSubtask = true))
    }

    @Test
    fun stepsForAccessibility() {
        assertEquals(Drop("", "a2", "a3"), TaskDrag.step(rows, "A", up = false))
        assertNull(TaskDrag.step(rows, "A", up = true))
        assertEquals(Drop("A", null, "a1"), TaskDrag.step(rows, "A2", up = true))
    }

    @Test
    fun dueDatesShortcutsAndPresets() {
        val saturday = LocalDate.parse("2026-12-19")
        val s = DueDates.shortcuts(saturday)
        assertEquals(LocalDate.parse("2026-12-20"), s[1].date)
        assertEquals(LocalDate.parse("2026-12-26"), s[2].date) // next Saturday, not today
        assertEquals(LocalDate.parse("2026-12-21"), s[3].date) // next Monday
        assertNull(s[4].date)
        // December 2026 starts on a Tuesday: one empty Monday cell.
        val grid = DueDates.monthGrid(java.time.YearMonth.of(2026, 12))
        assertNull(grid[0][0])
        assertEquals(LocalDate.parse("2026-12-01"), grid[0][1])
        assertEquals(7, grid.last().size)
        // Moving a weekly preset moves its day.
        val due = Due(LocalDate.parse("2026-12-21"), "", "FREQ=WEEKLY;BYDAY=MO")
        assertEquals("FREQ=WEEKLY;BYDAY=TU", DueDates.withDate(due, LocalDate.parse("2026-12-22")).rrule)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=-1", DueDates.repeatPresets(LocalDate.parse("2026-01-31"))[4].rrule)
        assertEquals("Sans date", DueDates.summary(Due(null), saturday))
        assertEquals("Demain · 09:00 · ↻ chaque jour", DueDates.summary(Due(saturday.plusDays(1), "09:00", "FREQ=DAILY"), saturday))
    }
}
