package io.github.vincpad.farouk.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Redraws the widgets (after a Room write, at midnight, after a clock or time
 * zone change) and keeps an alarm for the next midnight, when « aujourd'hui »
 * and « en retard » change.
 */
object WidgetRefresh {
    private const val ACTION_MIDNIGHT = "io.github.vincpad.farouk.widget.MIDNIGHT"

    suspend fun refresh(context: Context) {
        val ids = GlanceAppWidgetManager(context).getGlanceIds(TaskWidget::class.java)
        if (ids.isEmpty()) return
        TaskWidget().updateAll(context)
        scheduleMidnight(context)
    }

    private fun scheduleMidnight(context: Context) {
        val next =
            ZonedDateTime
                .now(ZoneId.of("Europe/Paris"))
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(ZoneId.of("Europe/Paris"))
                .plusMinutes(1)
        val intent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, MidnightReceiver::class.java).setAction(ACTION_MIDNIGHT),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        // Inexact is fine: a few minutes late at midnight does not matter.
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, next.toInstant().toEpochMilli(), intent)
    }
}

class MidnightReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                WidgetRefresh.refresh(context)
            } finally {
                result.finish()
            }
        }
    }
}
