package io.github.vincpad.farouk

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.github.vincpad.farouk.ui.FaroukRoot
import io.github.vincpad.farouk.ui.theme.FaroukTheme
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TASK_ID = "task_id"

        /** Opens a task's detail (notification, widget). */
        fun openTask(
            context: Context,
            taskId: String,
        ) = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_TASK_ID, taskId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    /** Task asked for by the launching intent, consumed once shown. */
    private val taskToOpen = MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_TASK_ID)?.let { taskToOpen.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) taskToOpen.value = intent.getStringExtra(EXTRA_TASK_ID)
        // Always dark: light icons on the status and navigation bars.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            FaroukTheme {
                // FaroukTheme draws the mineral background behind every screen.
                val openTask by taskToOpen.collectAsStateWithLifecycle()
                FaroukRoot(openTask = openTask, onTaskOpened = { taskToOpen.value = null })
            }
        }
    }
}
