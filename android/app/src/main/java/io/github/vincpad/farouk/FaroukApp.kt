package io.github.vincpad.farouk

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.notify.ReminderScheduler
import io.github.vincpad.farouk.widget.WidgetRefresh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class FaroukApp :
    Application(),
    Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var db: AppDatabase

    @Inject lateinit var reminders: ReminderScheduler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        // Any change of tasks or reminders (local write or sync) reschedules
        // the alarms.
        scope.launch {
            combine(db.tasks().observeAll(), db.refs().observeReminders()) { _, _ -> }
                .debounce(1_000)
                .collect { reminders.reschedule() }
        }
        // Any change of what the widget shows (local write or sync) redraws it.
        scope.launch {
            combine(
                db.tasks().observeAll(),
                db.refs().observeProjects(),
                db.refs().observeMembers(),
                db.refs().observeSpaces(),
            ) { _, _, _, _ -> }
                .debounce(500)
                .collect { WidgetRefresh.refresh(this@FaroukApp) }
        }
    }
}
