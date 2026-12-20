package io.github.vincpad.dory

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.github.vincpad.dory.ui.DoryRoot
import io.github.vincpad.dory.ui.theme.DoryTheme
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
            DoryTheme {
                // Screens without a Scaffold (login) get the theme background too.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val openTask by taskToOpen.collectAsStateWithLifecycle()
                    DoryRoot(openTask = openTask, onTaskOpened = { taskToOpen.value = null })
                }
            }
        }
    }
}
