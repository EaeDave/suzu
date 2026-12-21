package xyz.eaedave.suzu

import android.app.Application
import android.content.res.Configuration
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
    locales = resources.configuration.locales.toLanguageTags()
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

  // A new language (the system's, or the one picked for Suzu) redraws the widget in it.
  private var locales = ""

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    val now = newConfig.locales.toLanguageTags()
    // A throw on this thread would kill the app.
    if (now != locales) thread(name = "suzu-language") { runCatching { runBlocking { SuzuWidget.refresh(this@SuzuApp) } } }
    locales = now
  }
}
