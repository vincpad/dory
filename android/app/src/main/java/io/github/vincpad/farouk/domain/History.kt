package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.TaskEntity
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class DoneDay(
    val date: LocalDate,
    val tasks: List<TaskEntity>,
)

data class TrashItem(
    val task: TaskEntity,
    /** Subtasks deleted with it (same deletion time), restored with it. */
    val children: List<TaskEntity>,
    /** Its parent, when still in the trash: restored too, or the task would stay hidden. */
    val parent: TaskEntity? = null,
) {
    /** Tasks to un-delete, parent first. */
    val restoreSet: List<TaskEntity> get() = listOfNotNull(parent) + task + children
}

/** « Terminées » and « Corbeille », same rules as web/src/lib/history.ts. */
object History {
    private val pbFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'").withZone(ZoneId.of("UTC"))

    /** Local day of a PocketBase datetime in the task's time zone. */
    fun localDay(
        datetime: String,
        timezone: String,
    ): LocalDate? =
        runCatching {
            val instant = java.time.Instant.from(pbFormat.parse(datetime))
            instant.atZone(runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.of("Europe/Paris"))).toLocalDate()
        }.getOrNull()

    /** Completed tasks, most recent first, grouped by completion day. */
    fun doneDays(
        tasks: List<TaskEntity>,
        inScope: (TaskEntity) -> Boolean,
    ): List<DoneDay> =
        tasks
            .filter { it.status == "done" && it.deletedAt.isEmpty() && it.completedAt.isNotEmpty() && inScope(it) }
            .sortedByDescending { it.completedAt }
            .groupBy { localDay(it.completedAt, it.timezone) ?: LocalDate.MIN }
            .map { (date, list) -> DoneDay(date, list) }

    /** Deleted tasks as restorable items: a task and the subtasks deleted with it. */
    fun trashItems(deleted: List<TaskEntity>): List<TrashItem> {
        val byId = deleted.associateBy { it.id }
        // A subtask is listed under its parent only when deleted with it (same time).
        return deleted
            .filter { it.parentId.isEmpty() || byId[it.parentId]?.deletedAt != it.deletedAt }
            .sortedByDescending { it.deletedAt }
            .map { task ->
                TrashItem(task, deleted.filter { it.parentId == task.id && it.deletedAt == task.deletedAt }, byId[task.parentId])
            }
    }

    private val longDay = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)
    private val stampDay = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH)

    /** « Aujourd'hui · mardi 22 décembre 2026 », « Hier · … », or the date alone. */
    fun dayTitle(
        date: LocalDate,
        today: LocalDate,
    ): String {
        val long = date.format(longDay)
        return when (date) {
            today -> "Aujourd'hui · $long"
            today.minusDays(1) -> "Hier · $long"
            else -> long.replaceFirstChar { it.titlecase(Locale.FRENCH) }
        }
    }

    /** « 21 décembre 2026 » for a deletion stamp. */
    fun stampDate(
        datetime: String,
        timezone: String,
    ): String = localDay(datetime, timezone)?.format(stampDay).orEmpty()

    /** « 0 o », « 512 o », « 1,5 Ko », « 3,4 Mo ». */
    fun formatBytes(bytes: Long): String {
        val units = listOf("o", "Ko", "Mo", "Go")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        val text = if (unit == 0) bytes.toString() else DecimalFormat("0.#", DecimalFormatSymbols(Locale.FRENCH)).format(value)
        return "$text ${units[unit]}"
    }
}
