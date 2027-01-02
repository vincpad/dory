package io.github.vincpad.farouk.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

/** The tables shared with the Go server and the web app (shared/fixtures). */
class SharedFixturesTest {
    private fun fixture(name: String): JsonObject {
        val stream = javaClass.classLoader!!.getResourceAsStream(name) ?: error("missing fixture $name")
        return Json.parseToJsonElement(stream.reader().readText()).jsonObject
    }

    private fun JsonElement?.str(): String? = if (this == null || this is JsonNull) null else jsonPrimitive.content

    @Test
    fun fractionalIndexBetween() {
        val f = fixture("fractional_index.json")
        for (c in f["between"]!!.jsonArray.map { it.jsonObject }) {
            val a = c["a"].str()
            val b = c["b"].str()
            if (c["error"]?.jsonPrimitive?.booleanOrNull == true) {
                try {
                    FractionalIndex.keyBetween(a, b)
                    fail("between($a, $b) must fail")
                } catch (_: IllegalArgumentException) {
                }
            } else {
                assertEquals("between($a, $b)", c["expected"].str(), FractionalIndex.keyBetween(a, b))
            }
        }
    }

    @Test
    fun fractionalIndexNKeysAndSequences() {
        val f = fixture("fractional_index.json")
        for (c in f["nKeys"]!!.jsonArray.map { it.jsonObject }) {
            val expected = (c["expected"] as JsonArray).map { it.jsonPrimitive.content }
            assertEquals(expected, FractionalIndex.keysBetween(c["a"].str(), c["b"].str(), c["n"]!!.jsonPrimitive.int))
        }
        val seq = f["sequences"]!!.jsonObject
        var last: String? = null
        for (k in seq["appended"]!!.jsonArray) {
            last = FractionalIndex.keyBetween(last, null)
            assertEquals(k.jsonPrimitive.content, last)
        }
        var first: String? = null
        for (k in seq["prepended"]!!.jsonArray) {
            first = FractionalIndex.keyBetween(null, first)
            assertEquals(k.jsonPrimitive.content, first)
        }
        var hi = "a1"
        for (k in seq["narrowing"]!!.jsonArray) {
            hi = FractionalIndex.keyBetween("a0", hi)
            assertEquals(k.jsonPrimitive.content, hi)
        }
    }

    @Test
    fun recurrenceCases() {
        val cases = fixture("recurrence.json")["cases"]!!.jsonArray.map { it.jsonObject }
        assertTrue("at least 25 cases", cases.size >= 25)
        val failures = mutableListOf<String>()
        for (c in cases) {
            val id = c["id"].str()
            val expected = c["expected"]!!.jsonObject
            val completedOn = LocalDate.parse(c["completed_on"].str())
            val got =
                Recurrence.next(
                    rrule = c["rrule"].str()!!,
                    mode = c["mode"].str()!!,
                    catchUp = c["catch_up"]?.jsonPrimitive?.booleanOrNull ?: false,
                    dueDate = LocalDate.parse(c["due_date"].str()),
                    completedOn = completedOn,
                    today = c["today"].str()?.let(LocalDate::parse) ?: completedOn,
                )
            val wantDate = expected["next_due_date"].str()
            if (wantDate == null) {
                if (!got.ended) failures += "$id: want end of series, got ${got.nextDueDate}"
            } else if (got.nextDueDate?.toString() != wantDate || got.rrule != expected["rrule"].str()) {
                failures += "$id: got ${got.nextDueDate} ${got.rrule}, want $wantDate ${expected["rrule"].str()}"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun firstOccurrenceIgnoresInterval() {
        val today = LocalDate.parse("2026-12-19")
        assertEquals(LocalDate.parse("2026-12-22"), Recurrence.firstOccurrence("FREQ=WEEKLY;INTERVAL=2;BYDAY=TU", today))
        assertEquals(today, Recurrence.firstOccurrence("FREQ=WEEKLY;BYDAY=SA", today))
        assertEquals(LocalDate.parse("2026-12-31"), Recurrence.firstOccurrence("FREQ=MONTHLY;BYMONTHDAY=-1", today))
        assertNull(Recurrence.firstOccurrence("FREQ=DAILY;UNTIL=20261201", today))
    }
}
