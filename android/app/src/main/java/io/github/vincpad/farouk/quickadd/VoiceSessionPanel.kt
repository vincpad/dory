package io.github.vincpad.farouk.quickadd

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.remote.Draft
import io.github.vincpad.farouk.domain.TaskViews
import java.time.LocalDate

/** Bottom panel of the quick-add dialog: transcript, task cards, keyboard input. */
@Composable
fun VoiceSessionPanel(
    session: VoiceSession,
    listening: Boolean,
    partial: String,
    keyboard: Boolean,
    onToggleMic: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val state by session.state.collectAsStateWithLifecycle()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier =
                Modifier
                    .fillMaxWidth()
                    // Swallow taps so they do not reach the scrim.
                    .clickable(remember { MutableInteractionSource() }, null) {},
        ) {
            Column(
                Modifier.padding(16.dp).navigationBarsPadding().imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (listening) R.string.voice_listening else R.string.voice_paused),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).testTag("voice-status"),
                    )
                    FilledIconButton(onClick = onToggleMic, modifier = Modifier.testTag("voice-mic")) {
                        Icon(
                            if (listening) Icons.Default.Mic else Icons.Default.MicOff,
                            stringResource(if (listening) R.string.voice_pause else R.string.voice_resume),
                        )
                    }
                }
                if (partial.isNotEmpty()) {
                    Text(partial, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (state.analyzing > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(
                    Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.cards, key = { it.key }) { card ->
                        VoiceCardItem(card, onRename = { session.rename(card.key, it) }, onRemove = { session.remove(card.key) })
                    }
                }
                if (state.simulated) {
                    Text(
                        stringResource(R.string.parse_simulated),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (keyboard || !listening) TypedPassage(autoFocus = keyboard, onSubmit = session::submit)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    val count = state.cards.size
                    Button(
                        onClick = onSave,
                        enabled = (count > 0 || state.analyzing > 0) && !state.saving,
                        modifier = Modifier.testTag("voice-save"),
                    ) {
                        Text(
                            if (count == 0) {
                                stringResource(R.string.save)
                            } else {
                                pluralStringResource(R.plurals.voice_save, count, count)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TypedPassage(
    autoFocus: Boolean,
    onSubmit: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(autoFocus) { if (autoFocus) focus.requestFocus() }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text(stringResource(R.string.quick_add_hint)) },
        trailingIcon = {
            IconButton(onClick = {
                onSubmit(text)
                text = ""
            }, enabled = text.isNotBlank(), modifier = Modifier.testTag("voice-send")) {
                Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.analyze))
            }
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("voice-text"),
    )
}

@Composable
private fun VoiceCardItem(
    card: VoiceCard,
    onRename: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().testTag("voice-card")) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = card.title,
                    onValueChange = onRename,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                val draft = card.draft
                if (draft == null) {
                    Text(
                        stringResource(R.string.voice_to_parse),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    DraftChips(draft)
                }
            }
            IconButton(onClick = onRemove) { Icon(Icons.Default.Close, stringResource(R.string.voice_remove)) }
        }
    }
}

@Composable
private fun DraftChips(draft: Draft) {
    val chips =
        buildList {
            if (draft.dueDate.isNotEmpty()) {
                val due = TaskViews.formatDue(LocalDate.parse(draft.dueDate), LocalDate.now())
                add(if (draft.dueTime.isNotEmpty()) "$due ${draft.dueTime}" else due)
            }
            if (draft.rrule.isNotEmpty()) add("↻")
            if (draft.priority < 4) add("P${draft.priority}")
            draft.labels.forEach { add("#${it.name}") }
            if (draft.subtasks.isNotEmpty()) add("☐ ${draft.subtasks.size}")
            if (draft.reminders.isNotEmpty()) add("⏰")
        }
    if (chips.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (chip in chips) AssistChip(onClick = {}, label = { Text(chip) })
    }
}
