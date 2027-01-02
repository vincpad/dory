package io.github.vincpad.farouk.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.EntryPointAccessors
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.ui.theme.FaroukTheme
import kotlinx.coroutines.launch

/**
 * Shown when the widget is placed (and to reconfigure it): which space it
 * lists, Pro, Perso or every space.
 */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Leaving without a choice cancels the placement.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val spaces =
            EntryPointAccessors
                .fromApplication(this, WidgetEntryPoint::class.java)
                .database()
                .refs()
                .observeSpaces()
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            FaroukTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val list by spaces.collectAsState(initial = emptyList())
                    Column(
                        Modifier.safeDrawingPadding().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(stringResource(R.string.widget_config_title), style = MaterialTheme.typography.headlineSmall)
                        Choice(stringResource(R.string.widget_all_spaces), "") { choose(appWidgetId, it) }
                        for (space in list) Choice(space.name, space.id) { choose(appWidgetId, it) }
                    }
                }
            }
        }
    }

    private fun choose(
        appWidgetId: Int,
        spaceId: String,
    ) = lifecycleScope.launch {
        val glanceId = GlanceAppWidgetManager(this@WidgetConfigActivity).getGlanceIdBy(appWidgetId)
        updateAppWidgetState(this@WidgetConfigActivity, glanceId) { it[TaskWidget.SPACE] = spaceId }
        TaskWidget().update(this@WidgetConfigActivity, glanceId)
        WidgetRefresh.refresh(this@WidgetConfigActivity)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }
}

@androidx.compose.runtime.Composable
private fun Choice(
    label: String,
    spaceId: String,
    onChoose: (String) -> Unit,
) {
    OutlinedButton(
        onClick = { onChoose(spaceId) },
        modifier = Modifier.fillMaxWidth().testTag("widget-space:$label"),
    ) { Text(label) }
}
