package io.github.vincpad.farouk.quickadd

import io.github.vincpad.farouk.data.remote.Draft
import io.github.vincpad.farouk.data.remote.ParseManyResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A task found in a passage; [draft] is null when the analysis failed (saved as to_parse). */
data class VoiceCard(
    val key: Int,
    val raw: String,
    val draft: Draft?,
) {
    val title get() = draft?.title ?: raw
}

data class VoiceSessionState(
    val cards: List<VoiceCard> = emptyList(),
    val analyzing: Int = 0,
    val simulated: Boolean = false,
    val saving: Boolean = false,
)

/**
 * Continuous dictation (SPECS « Dictée continue »): each finished passage is
 * parsed with multiple=true and its tasks are appended as cards; a failed
 * passage becomes one raw card. Speech capture lives in the activity.
 */
class VoiceSession(
    private val scope: CoroutineScope,
    /** Null when the server cannot be reached. */
    private val parse: suspend (String) -> ParseManyResponse?,
    private val saveDraft: suspend (Draft, String) -> Unit,
    private val saveRaw: suspend (String) -> Unit,
) {
    private val mutable = MutableStateFlow(VoiceSessionState())
    val state: StateFlow<VoiceSessionState> = mutable
    private var nextKey = 0

    fun submit(passage: String) {
        val text = passage.trim()
        if (text.isEmpty()) return
        mutable.update { it.copy(analyzing = it.analyzing + 1) }
        scope.launch {
            val response = runCatching { parse(text) }.getOrNull()
            val found = cardsFrom(response, text)
            mutable.update {
                it.copy(
                    cards = it.cards + found,
                    analyzing = it.analyzing - 1,
                    simulated = it.simulated || response?.provider == "fake",
                )
            }
        }
    }

    private fun cardsFrom(
        response: ParseManyResponse?,
        raw: String,
    ): List<VoiceCard> {
        val items = response?.takeIf { it.status == "ok" }?.items.orEmpty()
        if (items.isEmpty()) return listOf(VoiceCard(nextKey++, raw, null))
        return items.map { VoiceCard(nextKey++, raw, it.draft) }
    }

    fun remove(key: Int) = mutable.update { s -> s.copy(cards = s.cards.filterNot { it.key == key }) }

    fun rename(
        key: Int,
        title: String,
    ) = mutable.update { s ->
        s.copy(
            cards =
                s.cards.map {
                    when {
                        it.key != key -> it
                        it.draft != null -> it.copy(draft = it.draft.copy(title = title))
                        else -> it.copy(raw = title)
                    }
                },
        )
    }

    /** Waits for pending analyses, then saves every card; returns how many tasks were saved. */
    suspend fun saveAll(): Int {
        mutable.update { it.copy(saving = true) }
        val cards = state.first { it.analyzing == 0 }.cards
        for (card in cards) {
            val title = card.title.trim()
            if (title.isEmpty()) continue
            if (card.draft != null) saveDraft(card.draft.copy(title = title), card.raw) else saveRaw(title)
        }
        mutable.value = VoiceSessionState()
        return cards.count { it.title.isNotBlank() }
    }
}
