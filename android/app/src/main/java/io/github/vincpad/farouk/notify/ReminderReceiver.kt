package io.github.vincpad.farouk.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.domain.TaskViews
import io.github.vincpad.farouk.widget.WidgetRefresh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** Rings a reminder, and handles the notification actions. */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var db: AppDatabase

    @Inject lateinit var repo: TaskRepository

    @Inject lateinit var scheduler: ReminderScheduler

    @Inject lateinit var session: SessionStore

    @Inject lateinit var clock: Clock

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                session.load()
                handle(context, intent.action, taskId)
            } finally {
                result.finish()
            }
        }
    }

    private suspend fun handle(
        context: Context,
        action: String?,
        taskId: String,
    ) {
        val task = db.tasks().get(taskId) ?: return
        val zone = runCatching { ZoneId.of(task.timezone) }.getOrDefault(ZoneId.of("Europe/Paris"))
        val today = LocalDate.now(clock.withZone(zone))
        when (action) {
            ACTION_RING -> {
                if (task.status != "open" || task.deletedAt.isNotEmpty()) return
                val spaceId =
                    db
                        .refs()
                        .members()
                        .firstOrNull { it.projectId == task.projectId && it.userId == session.cached.userId }
                        ?.spaceId
                        .orEmpty()
                val day = if (task.dueDate.isEmpty()) "" else TaskViews.formatDue(LocalDate.parse(task.dueDate), today)
                val text = listOf(day, task.dueTime).filter { it.isNotEmpty() }.joinToString(" à ")
                Notifications.showReminder(context, task, spaceId, text)
            }
            ACTION_DONE -> {
                dismiss(context, taskId)
                if (task.status == "open") repo.toggleComplete(taskId)
            }
            ACTION_SNOOZE -> {
                dismiss(context, taskId)
                scheduler.snooze(taskId)
            }
            ACTION_TOMORROW -> {
                dismiss(context, taskId)
                repo.update(taskId) { it.copy(dueDate = today.plusDays(1).toString()) }
            }
        }
    }

    private fun dismiss(
        context: Context,
        taskId: String,
    ) = NotificationManagerCompat.from(context).cancel(Notifications.notificationId(taskId))

    companion object {
        const val ACTION_RING = "io.github.vincpad.farouk.REMINDER"
        const val ACTION_DONE = "io.github.vincpad.farouk.DONE"
        const val ACTION_SNOOZE = "io.github.vincpad.farouk.SNOOZE"
        const val ACTION_TOMORROW = "io.github.vincpad.farouk.TOMORROW"
        const val EXTRA_TASK_ID = "task_id"
    }
}

/** Boot, clock and timezone changes, app update: alarms must be set again. */
@AndroidEntryPoint
class SystemEventsReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: ReminderScheduler

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                scheduler.reschedule()
                // Boot, clock or time zone change: « aujourd'hui » may differ.
                WidgetRefresh.refresh(context)
            } finally {
                result.finish()
            }
        }
    }
}
