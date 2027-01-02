package io.github.vincpad.farouk.domain

import org.dmfs.rfc5545.DateTime
import org.dmfs.rfc5545.recur.Freq
import org.dmfs.rfc5545.recur.RecurrenceRule
import java.time.LocalDate

/**
 * Next occurrence of a recurring task when one occurrence is completed. Same
 * semantics as server/recurrence (Go) and web/src/lib/occurrence.ts, pinned by
 * shared/fixtures/recurrence.json (docs/decisions/0004-recurrence.md).
 *
 * Rules run on local calendar dates (all-day, floating): the due time never
 * moves, so DST changes cannot shift a task.
 */
object Recurrence {
    const val MODE_FIXED = "fixed"
    const val MODE_AFTER_COMPLETION = "after_completion"

    data class Result(
        /** Null when the series ended. */
        val nextDueDate: LocalDate?,
        /** Rule to store: COUNT holds the remaining occurrences. */
        val rrule: String,
    ) {
        val ended get() = nextDueDate == null
    }

    private val countPart = Regex("(^|;)COUNT=\\d+")

    /**
     * - fixed: first occurrence after the completed one, the due date anchoring
     *   the series; without catch_up, occurrences before today are skipped.
     * - after_completion: completion date + INTERVAL × FREQ, BY* ignored.
     * - COUNT = remaining occurrences (completed and skipped ones consumed);
     *   UNTIL is inclusive.
     */
    fun next(
        rrule: String,
        mode: String,
        catchUp: Boolean,
        dueDate: LocalDate,
        completedOn: LocalDate,
        today: LocalDate = completedOn,
    ): Result {
        val rule = parse(rrule)
        val count = rule.count ?: 0
        val ended = Result(null, rrule)
        var consumed = 1
        val next: LocalDate?

        if (mode == MODE_AFTER_COMPLETION) {
            val interval = maxOf(rule.interval, 1).toLong()
            next =
                when (rule.freq) {
                    Freq.DAILY -> completedOn.plusDays(interval)
                    Freq.WEEKLY -> completedOn.plusWeeks(interval)
                    // plusMonths/plusYears clamp to the end of the month.
                    Freq.MONTHLY -> completedOn.plusMonths(interval)
                    Freq.YEARLY -> completedOn.plusYears(interval)
                    else -> null
                }
            val until = rule.until?.let { toLocalDate(it) }
            if (next == null || (until != null && next.isAfter(until))) return ended
        } else {
            val it = rule.iterator(toDateTime(dueDate))
            var candidate: LocalDate? = null
            // First instance strictly after the completed occurrence.
            while (it.hasNext()) {
                val d = toLocalDate(it.nextDateTime())
                if (d.isAfter(dueDate)) {
                    candidate = d
                    break
                }
            }
            while (candidate != null && !catchUp && candidate.isBefore(today)) {
                consumed++
                candidate = if (it.hasNext()) toLocalDate(it.nextDateTime()) else null
            }
            next = candidate
        }
        if (next == null || (count > 0 && consumed >= count)) return ended

        val stored = if (count > 0) countPart.replace(rrule) { "${it.groupValues[1]}COUNT=${count - consumed}" } else rrule
        return Result(next, stored)
    }

    /** First date on or after [today] matching the pattern, INTERVAL ignored. */
    fun firstOccurrence(
        rrule: String,
        today: LocalDate,
    ): LocalDate? {
        val rule = parse(rrule)
        rule.interval = 1
        val it = rule.iterator(toDateTime(today))
        while (it.hasNext()) {
            val d = toLocalDate(it.nextDateTime())
            if (!d.isBefore(today)) return d
        }
        return null
    }

    private fun parse(rrule: String): RecurrenceRule = RecurrenceRule(rrule.removePrefix("RRULE:"))

    private fun toDateTime(d: LocalDate) = DateTime(d.year, d.monthValue - 1, d.dayOfMonth)

    private fun toLocalDate(d: DateTime): LocalDate = LocalDate.of(d.year, d.month + 1, d.dayOfMonth)
}
