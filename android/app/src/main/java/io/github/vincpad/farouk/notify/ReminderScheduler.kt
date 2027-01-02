package io.github.vincpad.farouk.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.domain.ReminderPlanner
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local reminders with AlarmManager: reliable offline (docs/SPECS.md § Rappels).
 * [reschedule] cancels every alarm it set before and sets the current plan;
 * it runs after each change of tasks or reminders in Room (local writes and
 * sync), at boot, and when the time or timezone changes.
 */
@Singleton
class ReminderScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val db: AppDatabase,
        private val session: SessionStore,
        private val clock: Clock,
    ) {
        private val alarms = context.getSystemService(AlarmManager::class.java)
        private val prefs = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)

        /** Exact alarms need SCHEDULE_EXACT_ALARM (denied by default since Android 14). */
        fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

        suspend fun reschedule() {
            val userId = session.load().userId
            Notifications.ensureChannels(context, db.refs().spaces())
            val plan =
                if (userId.isEmpty()) {
                    emptyList()
                } else {
                    ReminderPlanner.plan(db.tasks().all(), db.refs().reminders(), userId, Instant.now(clock))
                }
            val previous = prefs.getStringSet(KEY_SET, emptySet()).orEmpty()
            for (reminderId in previous - plan.map { it.reminderId }.toSet()) alarms.cancel(pending(reminderId, null))
            for (alarm in plan) set(alarm.reminderId, alarm.taskId, alarm.at.toEpochMilli())
            prefs.edit().putStringSet(KEY_SET, plan.map { it.reminderId }.toSet()).apply()
        }

        /** "+1 h" from a notification: a one-off alarm, not stored on the server. */
        fun snooze(
            taskId: String,
            minutes: Long = 60,
        ) = set("snooze:$taskId", taskId, Instant.now(clock).plusSeconds(minutes * 60).toEpochMilli())

        private fun set(
            reminderId: String,
            taskId: String,
            atMillis: Long,
        ) {
            val intent = pending(reminderId, taskId)
            if (canScheduleExact()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
            } else {
                // Without the permission: within a few minutes, still in Doze.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
            }
        }

        private fun pending(
            reminderId: String,
            taskId: String?,
        ): PendingIntent {
            val intent =
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ReminderReceiver.ACTION_RING)
                    .setData(android.net.Uri.parse("farouk://reminder/$reminderId"))
            if (taskId != null) intent.putExtra(ReminderReceiver.EXTRA_TASK_ID, taskId)
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        companion object {
            private const val KEY_SET = "scheduled"
        }
    }
