package io.github.vincpad.farouk.quickadd

import io.github.vincpad.farouk.data.remote.Draft
import io.github.vincpad.farouk.data.remote.ParseItem
import io.github.vincpad.farouk.data.remote.ParseManyResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class VoiceSessionTest {
    private val savedDrafts = mutableListOf<Pair<Draft, String>>()
    private val savedRaw = mutableListOf<String>()

    private fun TestScope.session(parse: suspend (String) -> ParseManyResponse?) =
        VoiceSession(
            scope = this,
            parse = parse,
            saveDraft = { d, raw -> savedDrafts += d to raw },
            saveRaw = { savedRaw += it },
        )

    private fun ok(vararg titles: String) = ParseManyResponse("ok", "fake", titles.map { ParseItem(Draft(title = it)) })

    @Test
    fun `each passage appends its tasks as cards`() =
        runTest(StandardTestDispatcher()) {
            val s = session { if (it.startsWith("acheter")) ok("Acheter du pain", "Acheter du lait") else ok("Appeler Paul") }
            s.submit("acheter du pain et du lait")
            s.submit("  appeler Paul  ")
            advanceUntilIdle()
            assertEquals(
                listOf("Acheter du pain", "Acheter du lait", "Appeler Paul"),
                s.state.value.cards
                    .map { it.title },
            )
            assertEquals(
                "appeler Paul",
                s.state.value.cards[2]
                    .raw,
            )
            assertEquals(true, s.state.value.simulated)
        }

    @Test
    fun `failed or empty analysis keeps the raw passage, saved as to_parse`() =
        runTest(StandardTestDispatcher()) {
            val s =
                session {
                    when (it) {
                        "hors ligne" -> throw IOException("offline")
                        "quota" -> ParseManyResponse("to_parse", error = "quota")
                        else -> null
                    }
                }
            s.submit("hors ligne")
            s.submit("quota")
            s.submit("")
            advanceUntilIdle()
            assertEquals(
                listOf("hors ligne", "quota"),
                s.state.value.cards
                    .map { it.title },
            )
            s.state.value.cards
                .forEach { assertNull(it.draft) }
            s.saveAll()
            assertEquals(listOf("hors ligne", "quota"), savedRaw)
        }

    @Test
    fun `cards can be renamed and removed before saving`() =
        runTest(StandardTestDispatcher()) {
            val s = session { ok("Tondre", "Arroser", "Laver") }
            s.submit("jardin")
            advanceUntilIdle()
            val (a, b, c) = s.state.value.cards
            s.remove(b.key)
            s.rename(c.key, "Laver la voiture")
            s.rename(a.key, "  ")
            assertEquals(1, s.saveAll())
            assertEquals(listOf("Laver la voiture" to "jardin"), savedDrafts.map { it.first.title to it.second })
            assertEquals(emptyList<VoiceCard>(), s.state.value.cards)
        }

    @Test
    fun `save waits for passages still being analysed`() =
        runTest(StandardTestDispatcher()) {
            val gate = CompletableDeferred<Unit>()
            val s =
                session {
                    gate.await()
                    ok("Dernière tâche")
                }
            s.submit("dernière tâche")
            val saving = async { s.saveAll() }
            advanceUntilIdle()
            assertEquals(true, s.state.value.saving)
            gate.complete(Unit)
            assertEquals(1, saving.await())
            assertEquals(listOf("Dernière tâche"), savedDrafts.map { it.first.title })
        }

    @Test
    fun `server multi-task response decodes`() {
        val body =
            """{"status":"ok","provider":"gemini","items":[{"draft":{"title":"Sortir les poubelles","due_date":"2026-12-21",""" +
                """"rrule":"FREQ=WEEKLY;BYDAY=MO","recurrence_mode":"fixed","priority":4},"warnings":[]}]}"""
        val r = Json { ignoreUnknownKeys = true }.decodeFromString(ParseManyResponse.serializer(), body)
        assertEquals(
            "Sortir les poubelles",
            r.items
                .single()
                .draft.title,
        )
        assertEquals(
            "FREQ=WEEKLY;BYDAY=MO",
            r.items
                .single()
                .draft.rrule,
        )
    }
}
