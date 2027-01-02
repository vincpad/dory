package io.github.vincpad.farouk.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.CheckboxDefaults
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dagger.hilt.android.EntryPointAccessors
import io.github.vincpad.farouk.MainActivity
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.domain.WidgetModel
import io.github.vincpad.farouk.quickadd.QuickAddActivity
import io.github.vincpad.farouk.ui.theme.DueLater
import io.github.vincpad.farouk.ui.theme.DueToday
import io.github.vincpad.farouk.ui.theme.Mineral
import io.github.vincpad.farouk.ui.theme.Overdue
import io.github.vincpad.farouk.ui.theme.priorityColor

/**
 * Home screen widget (docs/SPECS.md § Widget Android): next open tasks from
 * the local Room database (works offline), a checkbox to complete them, and
 * the voice and text quick-add buttons. « Verre minéral », like the app:
 * translucent panel (res/drawable/widget_glass.xml), green for today.
 */
class TaskWidget : GlanceAppWidget() {
    companion object {
        /** Space shown by this widget instance ("" = every space), chosen at placement. */
        val SPACE = stringPreferencesKey("space_id")
        val SMALL = DpSize(110.dp, 110.dp)
        val MEDIUM = DpSize(250.dp, 110.dp)
        val LARGE = DpSize(250.dp, 250.dp)
    }

    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM, LARGE))

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        val data = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).widgetData()
        val sources = data.sources()
        provideContent {
            val space = currentState(SPACE).orEmpty()
            val source by sources.collectAsState(initial = WidgetSource.Loading)
            TaskWidgetContent(WidgetData.state(source, space, data.today()))
        }
    }
}

class TaskWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = TaskWidget()
}

/** Checkbox of a widget line: completes the task (recurring: next occurrence). */
class ToggleTaskAction : ActionCallback {
    companion object {
        val TASK_ID = ActionParameters.Key<String>("task_id")
    }

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val id = parameters[TASK_ID] ?: return
        EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).tasks().toggleComplete(id)
        TaskWidget().update(context, glanceId)
    }
}

private val Text1 = ColorProvider(Mineral.Ink)
private val Text2 = ColorProvider(Mineral.InkMuted)

@Composable
fun TaskWidgetContent(state: WidgetState) {
    val context = LocalContext.current
    val small = LocalSize.current.width < TaskWidget.MEDIUM.width
    Column(
        GlanceModifier
            .fillMaxSize()
            .background(ImageProvider(R.drawable.widget_glass))
            .padding(14.dp),
    ) {
        when (state) {
            WidgetState.Loading -> Spacer(GlanceModifier.defaultWeight())
            WidgetState.LoggedOut -> {
                Text(
                    context.getString(R.string.widget_login),
                    style = TextStyle(color = Text1, fontSize = 14.sp),
                    modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()),
                )
            }
            is WidgetState.Ready -> if (small) SmallContent(state.model) else ListContent(state.model)
        }
        Spacer(GlanceModifier.height(8.dp))
        QuickAddButtons()
    }
}

@Composable
private fun Header(model: WidgetModel) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            model.title,
            style = TextStyle(color = Text1, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()),
        )
        if (model.todayCount > 0) {
            Text(
                LocalContext.current.resources.getQuantityString(R.plurals.widget_today_count, model.todayCount, model.todayCount),
                style = TextStyle(color = Text2, fontSize = 12.sp),
            )
        }
    }
}

@Composable
private fun ColumnScope.SmallContent(model: WidgetModel) {
    val context = LocalContext.current
    Column(
        GlanceModifier.defaultWeight().fillMaxWidth().clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            model.todayCount.toString(),
            style = TextStyle(color = ColorProvider(DueToday), fontSize = 32.sp, fontWeight = FontWeight.Bold),
        )
        Text(context.getString(R.string.widget_today), style = TextStyle(color = Text2, fontSize = 12.sp))
    }
}

@Composable
private fun ColumnScope.ListContent(model: WidgetModel) {
    val context = LocalContext.current
    Header(model)
    Spacer(GlanceModifier.height(6.dp))
    if (model.items.isEmpty()) {
        Box(GlanceModifier.defaultWeight().fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(context.getString(R.string.widget_empty), style = TextStyle(color = Text2, fontSize = 13.sp))
        }
        return
    }
    LazyColumn(GlanceModifier.defaultWeight().fillMaxWidth()) {
        items(model.items, itemId = { it.id.hashCode().toLong() }) { item ->
            Row(
                GlanceModifier.fillMaxWidth().padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = ColorProvider(priorityColor(item.priority))
                CheckBox(
                    checked = false,
                    onCheckedChange = actionRunCallback<ToggleTaskAction>(actionParametersOf(ToggleTaskAction.TASK_ID to item.id)),
                    colors = CheckboxDefaults.colors(checkedColor = tint, uncheckedColor = tint),
                    modifier = GlanceModifier.semantics { contentDescription = context.getString(R.string.complete_task, item.title) },
                )
                Column(
                    GlanceModifier.defaultWeight().clickable(actionStartActivity(MainActivity.openTask(context, item.id))),
                ) {
                    Text(item.title, maxLines = 1, style = TextStyle(color = Text1, fontSize = 14.sp))
                    Text(
                        item.due,
                        maxLines = 1,
                        style =
                            TextStyle(
                                color =
                                    ColorProvider(
                                        if (item.overdue) {
                                            Overdue
                                        } else if (item.today) {
                                            DueToday
                                        } else {
                                            DueLater
                                        },
                                    ),
                                fontSize = 12.sp,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickAddButtons() {
    val context = LocalContext.current
    Row(GlanceModifier.fillMaxWidth()) {
        WidgetButton(
            context.getString(R.string.widget_voice),
            actionStartActivity(QuickAddActivity.intent(context, QuickAddActivity.MODE_VOICE)),
            GlanceModifier.defaultWeight(),
        )
        Spacer(GlanceModifier.width(8.dp))
        WidgetButton(
            context.getString(R.string.widget_text),
            actionStartActivity(QuickAddActivity.intent(context, QuickAddActivity.MODE_TEXT)),
            GlanceModifier.defaultWeight(),
        )
    }
}

@Composable
private fun WidgetButton(
    label: String,
    action: androidx.glance.action.Action,
    modifier: GlanceModifier,
) {
    Box(
        modifier
            .height(40.dp)
            .background(ImageProvider(R.drawable.widget_button))
            .clickable(action),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = Text1, fontSize = 14.sp, fontWeight = FontWeight.Medium))
    }
}
