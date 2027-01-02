package io.github.vincpad.farouk.quickadd

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.vincpad.farouk.BuildConfig
import io.github.vincpad.farouk.MainActivity
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.remote.ParseManyResponse
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.ui.theme.FaroukTheme
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class VoiceSessionViewModel
    @Inject
    constructor(
        private val api: PocketBase,
        private val repo: TaskRepository,
        private val sessionStore: SessionStore,
        private val clock: Clock,
    ) : ViewModel() {
        val session =
            VoiceSession(
                scope = viewModelScope,
                parse = { text ->
                    val now = ZonedDateTime.now(clock).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                    api.json.decodeFromJsonElement(
                        ParseManyResponse.serializer(),
                        api.parse(text, now, "Europe/Paris", multiple = true),
                    )
                },
                saveDraft = { draft, raw -> repo.createFromDraft(draft, raw) },
                saveRaw = { repo.createToParse(it) },
            )

        suspend fun loggedIn() = sessionStore.load().loggedIn
    }

/**
 * Transparent quick-add dialog (home screen widget, app shortcuts, in-app mic):
 * continuous dictation, or the keyboard with [MODE_TEXT]. Debug builds accept
 * a [EXTRA_DEBUG_TEXT] passage in place of speech, for the emulator.
 */
@AndroidEntryPoint
class QuickAddActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_VOICE = "voice"
        const val MODE_TEXT = "text"
        const val EXTRA_DEBUG_TEXT = "debug_text"

        fun intent(
            context: Context,
            mode: String,
        ) = Intent(context, QuickAddActivity::class.java)
            .putExtra(EXTRA_MODE, mode)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    private val vm: VoiceSessionViewModel by viewModels()
    private var speech: SpeechInput? = null
    private var listening by mutableStateOf(false)
    private var partial by mutableStateOf("")
    private var keyboard by mutableStateOf(false)

    private val askMicrophone =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) speech?.start() else keyboard = true
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            if (!vm.loggedIn()) {
                Toast.makeText(this@QuickAddActivity, R.string.quick_add_login_first, Toast.LENGTH_LONG).show()
                startActivity(Intent(this@QuickAddActivity, MainActivity::class.java))
                finish()
            }
        }
        speech =
            SpeechInput(
                this,
                onPartial = { partial = it },
                onPassage = vm.session::submit,
                onListening = { listening = it },
                onFailure = { keyboard = true },
            )
        if (savedInstanceState == null) handle(intent)
        setContent {
            FaroukTheme(background = false) {
                VoiceSessionPanel(
                    session = vm.session,
                    listening = listening,
                    partial = partial,
                    keyboard = keyboard,
                    onToggleMic = { if (listening) speech?.stop() else startListening() },
                    onDismiss = ::finish,
                    onSave = ::saveAll,
                )
            }
        }
    }

    /** A new launch (widget, shortcut, adb) while the panel is open adds to the same session. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        keyboard = intent.getStringExtra(EXTRA_MODE) == MODE_TEXT
        val debugText = if (BuildConfig.DEBUG) intent.getStringExtra(EXTRA_DEBUG_TEXT) else null
        when {
            debugText != null -> vm.session.submit(debugText)
            keyboard -> speech?.stop()
            !listening -> startListening()
        }
    }

    private fun startListening() {
        keyboard = false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            speech?.start()
        } else {
            askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun saveAll() {
        speech?.stop()
        // Not the activity scope: the save must outlive the dialog closing.
        vm.viewModelScope.launch {
            val count = vm.session.saveAll()
            if (count > 0) {
                Toast
                    .makeText(
                        applicationContext,
                        resources.getQuantityString(R.plurals.quick_add_saved, count, count),
                        Toast.LENGTH_SHORT,
                    ).show()
            }
            finish()
        }
    }

    override fun onStop() {
        super.onStop()
        speech?.stop()
    }

    override fun onDestroy() {
        speech?.destroy()
        super.onDestroy()
    }
}
