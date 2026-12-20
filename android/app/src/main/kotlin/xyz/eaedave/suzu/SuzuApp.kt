package xyz.eaedave.suzu

import android.app.Application
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import xyz.eaedave.suzu.reminders.ReminderAlarm
import xyz.eaedave.suzu.sync.Push
import xyz.eaedave.suzu.sync.Sync
import xyz.eaedave.suzu.sync.SyncEvents
import xyz.eaedave.suzu.widget.SuzuWidget

class SuzuApp : Application() {
  override fun onCreate() {
    super.onCreate()
    // Firebase must be up before a push wakes the process: from a plain copy, no database or Keystore.
    Push.startSaved(this)
    // Database work never on the main thread. Every write and sync of tasks or habits sets the reminder alarm again.
    thread(name = "suzu-start") {
      Sync.start(this)
      ReminderAlarm.start(this)
    }
    // Listeners run on the sync's background thread.
    SyncEvents.add { context, _ -> runBlocking { SuzuWidget.refresh(context) } }
  }
}
