package io.github.vincpad.dory.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.vincpad.dory.MainActivity
import io.github.vincpad.dory.R
import io.github.vincpad.dory.data.local.SpaceEntity
import io.github.vincpad.dory.data.local.TaskEntity

/** Notification channels (one per space for reminders) and builders. */
object Notifications {
    const val SHARING_CHANNEL = "sharing"
    private const val REMINDER_PREFIX = "reminders-"

    fun reminderChannel(spaceId: String) = REMINDER_PREFIX + spaceId.ifEmpty { "default" }

    /** One reminder channel per space, so Pro and Perso can sound differently. */
    fun ensureChannels(
        context: Context,
        spaces: List<SpaceEntity>,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channels =
            spaces.map {
                NotificationChannel(
                    reminderChannel(it.id),
                    context.getString(R.string.channel_reminders, it.name),
                    NotificationManager.IMPORTANCE_HIGH,
                )
            } +
                NotificationChannel(
                    reminderChannel(""),
                    context.getString(R.string.channel_reminders_default),
                    NotificationManager.IMPORTANCE_HIGH,
                ) +
                NotificationChannel(SHARING_CHANNEL, context.getString(R.string.channel_sharing), NotificationManager.IMPORTANCE_DEFAULT)
        manager.createNotificationChannels(channels)
    }

    fun notificationId(taskId: String) = taskId.hashCode()

    fun showReminder(
        context: Context,
        task: TaskEntity,
        spaceId: String,
        text: String,
    ) {
        val open =
            PendingIntent.getActivity(
                context,
                notificationId(task.id),
                Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TASK_ID, task.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(context, reminderChannel(spaceId))
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(task.title)
                .setContentText(text)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(0, context.getString(R.string.action_done), action(context, ReminderReceiver.ACTION_DONE, task.id))
                .addAction(0, context.getString(R.string.action_snooze), action(context, ReminderReceiver.ACTION_SNOOZE, task.id))
                .addAction(0, context.getString(R.string.action_tomorrow), action(context, ReminderReceiver.ACTION_TOMORROW, task.id))
                .build()
        notify(context, notificationId(task.id), notification)
    }

    fun showSharing(
        context: Context,
        id: Int,
        title: String,
        body: String,
    ) {
        val open =
            PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification =
            NotificationCompat
                .Builder(context, SHARING_CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        notify(context, id, notification)
    }

    private fun action(
        context: Context,
        action: String,
        taskId: String,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (action + taskId).hashCode(),
            Intent(context, ReminderReceiver::class.java).setAction(action).putExtra(ReminderReceiver.EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun notify(
        context: Context,
        id: Int,
        notification: android.app.Notification,
    ) {
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            try {
                manager.notify(id, notification)
            } catch (_: SecurityException) {
                // POST_NOTIFICATIONS revoked meanwhile.
            }
        }
    }
}
