package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.ReminderEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Frozen clock: Saturday 19 December 2026, 10:00 in Paris (09:00 UTC). */
class ReminderPlannerTest {
    private val now = Instant.parse("2026-12-19T09:00:00Z")

    private fun task(
        id: String,
        due: String,
        time: String = "",
        f: TaskEntity.() -> TaskEntity = { this },
    ) = TaskEntity(id = id, projectId = "p", title = id, dueDate = due, dueTime = time).f()

    private fun offset(
        task: String,
        minutes: Int,
        user: String = "me",
    ) = ReminderEntity(id = "r-$task-$minutes", taskId = task, userId = user, type = "offset", offsetMinutes = minutes)

    @Test
    fun fireTimeInTheTaskTimezone() {
        // 14:00 Paris (UTC+1) minus 15 min = 12:45 UTC.
        assertEquals(Instant.parse("2026-12-19T12:45:00Z"), ReminderPlanner.fireTime(offset("a", -15), task("a", "2026-12-19", "14:00")))
        // Date only: 09:00 local.
        assertEquals(Instant.parse("2026-12-20T08:00:00Z"), ReminderPlanner.fireTime(offset("b", 0), task("b", "2026-12-20")))
        // No due date: no offset reminder.
        assertNull(ReminderPlanner.fireTime(offset("c", -15), task("c", "")))
        // Absolute reminder: its instant.
        val abs = ReminderEntity(id = "abs", taskId = "d", userId = "me", type = "absolute", remindAt = "2026-12-24 17:30:00.000Z")
        assertEquals(Instant.parse("2026-12-24T17:30:00Z"), ReminderPlanner.fireTime(abs, task("d", "")))
    }

    @Test
    fun dstChangesKeepTheLocalWallTime() {
        // 29 March 2026, spring forward: 09:00 Paris is 07:00 UTC (UTC+2).
        assertEquals(Instant.parse("2026-03-29T06:45:00Z"), ReminderPlanner.fireTime(offset("a", -15), task("a", "2026-03-29", "09:00")))
        // 25 October 2026, fall back: 09:00 Paris is 08:00 UTC again.
        assertEquals(Instant.parse("2026-10-25T07:45:00Z"), ReminderPlanner.fireTime(offset("a", -15), task("a", "2026-10-25", "09:00")))
    }

    @Test
    fun planKeepsFutureAlarmsOfOpenTasksForTheUser() {
        val tasks =
            listOf(
                task("today", "2026-12-19", "14:00"),
                task("past", "2026-12-19", "09:30"), // 09:15 already passed
                task("done", "2026-12-19", "18:00") { copy(status = "done") },
                task("deleted", "2026-12-19", "18:00") { copy(deletedAt = "x") },
                task("far", "2027-03-01", "09:00"), // beyond 30 days
                task("tomorrow", "2026-12-20", "08:00"),
            )
        val reminders =
            listOf(
                offset("today", -15),
                offset("past", -15),
                offset("done", -15),
                offset("deleted", -15),
                offset("far", 0),
                offset("tomorrow", 0),
                offset("today", -60, user = "someone-else"),
            )
        val plan = ReminderPlanner.plan(tasks, reminders, "me", now)
        assertEquals(listOf("today", "tomorrow"), plan.map { it.taskId })
        assertEquals(Instant.parse("2026-12-19T12:45:00Z"), plan[0].at)
    }

    @Test
    fun keyChangesWithTheOccurrence() {
        val r = offset("weekly", 0)
        val k1 = ReminderPlanner.plan(listOf(task("weekly", "2026-12-21", "20:00")), listOf(r), "me", now)[0].key
        val k2 = ReminderPlanner.plan(listOf(task("weekly", "2026-12-28", "20:00")), listOf(r), "me", now)[0].key
        assert(k1 != k2)
    }
}
