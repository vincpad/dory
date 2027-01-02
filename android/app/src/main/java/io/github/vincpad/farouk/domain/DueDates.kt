package io.github.vincpad.farouk.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** What the date panel edits: date (null = no date), time ("HH:mm" or ""), RRULE ("" = once). */
data class Due(
    val date: LocalDate?,
    val time: String = "",
    val rrule: String = "",
)

data class DueShortcut(
    val label: String,
    /** null = « Sans date ». */
    val date: LocalDate?,
)

data class RepeatPreset(
    val label: String,
    val rrule: String,
)

/** Date panel logic (shortcuts, calendar grid, repeat presets), kept pure for tests. */
object DueDates {
    private val FR = Locale.FRENCH
    private val monthTitle = DateTimeFormatter.ofPattern("LLLL yyyy", FR)
    private val longDay = DateTimeFormatter.ofPattern("EEE d MMM", FR)

    fun shortcuts(today: LocalDate): List<DueShortcut> =
        listOf(
            DueShortcut("Aujourd'hui", today),
            DueShortcut("Demain", today.plusDays(1)),
            DueShortcut("Ce week-end", today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))),
            DueShortcut("Semaine prochaine", today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))),
            DueShortcut("Sans date", null),
        )

    /** « lun. », « sam. 26 déc. » for the right side of a shortcut. */
    fun shortcutHint(
        date: LocalDate,
        today: LocalDate,
    ): String =
        if (date.isBefore(today.plusDays(7))) {
            date.dayOfWeek.getDisplayName(TextStyle.SHORT, FR)
        } else {
            date.format(longDay)
        }

    /** Weeks of a month, Monday first; null = a day of the neighbouring months. */
    fun monthGrid(month: YearMonth): List<List<LocalDate?>> {
        val first = month.atDay(1)
        val lead = first.dayOfWeek.value - 1
        val days: List<LocalDate?> = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        return days.chunked(7).map { week -> week + List(7 - week.size) { null } }
    }

    fun monthTitle(month: YearMonth): String = month.atDay(1).format(monthTitle).replaceFirstChar { it.titlecase(FR) }

    /** Summary at the top of the panel: « Sans date », « Demain · 09:00 · ↻ Chaque semaine ». */
    fun summary(
        due: Due,
        today: LocalDate,
    ): String {
        val date = due.date ?: return "Sans date"
        return buildString {
            append(TaskViews.formatDue(date, today))
            if (due.time.isNotEmpty()) append(" · ${due.time}")
            if (due.rrule.isNotEmpty()) append(" · ↻ ${repeatLabel(due.rrule, date)}")
        }
    }

    private val byDay =
        mapOf(
            DayOfWeek.MONDAY to "MO",
            DayOfWeek.TUESDAY to "TU",
            DayOfWeek.WEDNESDAY to "WE",
            DayOfWeek.THURSDAY to "TH",
            DayOfWeek.FRIDAY to "FR",
            DayOfWeek.SATURDAY to "SA",
            DayOfWeek.SUNDAY to "SU",
        )

    /** Common repetitions, based on the chosen date (anchor of the series). */
    fun repeatPresets(date: LocalDate): List<RepeatPreset> {
        val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, FR)
        // From the 29th on, « the last day » keeps the task in short months.
        val monthly =
            if (date.dayOfMonth >= 29) {
                RepeatPreset("Chaque mois, le dernier jour", "FREQ=MONTHLY;BYMONTHDAY=-1")
            } else {
                RepeatPreset("Chaque mois, le ${date.dayOfMonth}", "FREQ=MONTHLY;BYMONTHDAY=${date.dayOfMonth}")
            }
        return listOf(
            RepeatPreset("Ne pas répéter", ""),
            RepeatPreset("Chaque jour", "FREQ=DAILY"),
            RepeatPreset("Chaque jour ouvré (lun.–ven.)", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"),
            RepeatPreset("Chaque semaine, le $weekday", "FREQ=WEEKLY;BYDAY=${byDay.getValue(date.dayOfWeek)}"),
            monthly,
            RepeatPreset(
                "Chaque année, le ${date.format(DateTimeFormatter.ofPattern("d MMMM", FR))}",
                "FREQ=YEARLY;BYMONTH=${date.monthValue};BYMONTHDAY=${date.dayOfMonth}",
            ),
        )
    }

    /** Label of a rule: the preset's when it is one, else « personnalisée ». */
    fun repeatLabel(
        rrule: String,
        date: LocalDate,
    ): String =
        repeatPresets(date).firstOrNull { it.rrule == rrule && it.rrule.isNotEmpty() }?.label?.replaceFirstChar { it.lowercase() }
            ?: "répétition personnalisée"

    /** Moving the date of a weekly/monthly/yearly preset moves its anchor too. */
    fun withDate(
        due: Due,
        date: LocalDate?,
    ): Due {
        if (date == null) return Due(null)
        val old = due.date ?: return due.copy(date = date)
        val presetIndex = repeatPresets(old).indexOfFirst { it.rrule == due.rrule && it.rrule.isNotEmpty() }
        val rrule = if (presetIndex >= 0) repeatPresets(date)[presetIndex].rrule else due.rrule
        return due.copy(date = date, rrule = rrule)
    }
}
