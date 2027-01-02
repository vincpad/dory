package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.ReminderEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * When the user's reminders ring: same rules as the server scheduler
 * (server/notify/reminders.go), so a reminder rings at the same instant on the
 * phone as it would by Web Push.
 */
object ReminderPlanner {
    /** Due time assumed for a date-only task. */
    val DEFAULT_TIME: LocalTime = LocalTime.of(9, 0)

    /** Alarms are planned this far ahead; later ones at the next reschedule. */
    val HORIZON: Duration = Duration.ofDays(30)

    private val pbTimestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'").withZone(ZoneId.of("UTC"))

    data class Alarm(
        val reminderId: String,
        val taskId: String,
        val at: Instant,
        /** Changes with the occurrence: a recurring task rings again. */
        val key: String,
    )

    /**
     * Fire time of [reminder] for [task]: absolute instant, or due date and
     * time in the task's timezone plus the offset (DST-safe: computed in local
     * time, then converted).
     */
    fun fireTime(
        reminder: ReminderEntity,
        task: TaskEntity,
    ): Instant? {
        if (reminder.type == "absolute") {
            return runCatching { Instant.from(pbTimestamp.parse(reminder.remindAt)) }.getOrNull()
        }
        if (task.dueDate.isEmpty()) return null
        val zone = runCatching { ZoneId.of(task.timezone) }.getOrDefault(ZoneId.of("Europe/Paris"))
        val time = if (task.dueTime.isEmpty()) DEFAULT_TIME else runCatching { LocalTime.parse(task.dueTime) }.getOrNull() ?: return null
        val local = LocalDateTime.of(LocalDate.parse(task.dueDate), time)
        return local.atZone(zone).toInstant().plus(Duration.ofMinutes(reminder.offsetMinutes.toLong()))
    }

    /**
     * Alarms to set now for [userId]: reminders of open, live tasks firing
     * after [now] and within [HORIZON], earliest first.
     */
    fun plan(
        tasks: List<TaskEntity>,
        reminders: List<ReminderEntity>,
        userId: String,
        now: Instant,
    ): List<Alarm> {
        val byId = tasks.associateBy { it.id }
        return reminders
            .asSequence()
            .filter { it.userId == userId && it.deletedAt.isEmpty() }
            .mapNotNull { r ->
                val task = byId[r.taskId] ?: return@mapNotNull null
                if (task.deletedAt.isNotEmpty() || task.status != "open") return@mapNotNull null
                val at = fireTime(r, task) ?: return@mapNotNull null
                if (!at.isAfter(now) || at.isAfter(now.plus(HORIZON))) return@mapNotNull null
                Alarm(r.id, task.id, at, "${r.id}:${task.dueDate}:${task.dueTime}:${r.remindAt}")
            }.sortedBy { it.at }
            .toList()
    }
}
