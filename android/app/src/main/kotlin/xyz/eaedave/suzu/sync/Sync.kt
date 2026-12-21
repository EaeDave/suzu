package xyz.eaedave.suzu.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.update.Updates

internal const val TAG = "Suzu"

/**
 * What a finished sync tells the rest of the app. Register listeners in
 * SuzuApp.onCreate: the widget refreshes and the reminders reschedule there
 * whenever rows from the server changed this phone's data.
 */
object SyncEvents {
  fun interface Listener {
    /** Called on a background thread after a sync that changed `changed` rows here. */
    fun onSynced(context: Context, changed: Int)
  }

  private val listeners = CopyOnWriteArrayList<Listener>()
  private val busyState = MutableStateFlow(false)
  private val runsState = MutableStateFlow(0)

  /** A sync is out now. */
  val busy: StateFlow<Boolean> = busyState.asStateFlow()

  /** Counts finished syncs, so a screen can read the new status. */
  val runs: StateFlow<Int> = runsState.asStateFlow()

  fun add(listener: Listener) {
    listeners.add(listener)
  }

  fun remove(listener: Listener) {
    listeners.remove(listener)
  }

  internal fun started() {
    busyState.value = true
  }

  internal fun finished(context: Context, changed: Int) {
    busyState.value = false
    if (changed > 0) {
      for (listener in listeners) {
        try {
          listener.onSynced(context, changed)
        } catch (e: RuntimeException) {
          Log.e(TAG, "sync listener failed", e)
        }
      }
    }
    runsState.value++
  }
}

/** The app's sync: one [SyncClient] over the phone's database, with the token kept in the Keystore. */
object Sync {
  /** The tables whose writes are changes to send. */
  private val SYNCED = SyncClient.TABLES.keys.toTypedArray()

  fun client(context: Context) = SyncClient(Db.get(context), cipher = KeystoreCipher, appVersion = Updates.installed(context).orEmpty())

  /** One sync now, blocking. Then registers for push in the background when the server has push. */
  fun run(context: Context): SyncResult {
    val app = context.applicationContext
    SyncEvents.started()
    var result = SyncResult(SyncResult.OFF)
    try {
      result = client(app).sync()
      Log.i(TAG, "sync: ${result.status}, ${result.changed} changed")
    } finally {
      SyncEvents.finished(app, result.changed)
    }
    result.release?.let { Updates.announce(app, it.toString()) }
    if (result.ok) Push.registerLater(app)
    return result
  }

  /**
   * Connect on the settings screen, blocking: saves the server, brings
   * everything from it, then asks for its push setup and plans the next syncs.
   */
  fun connect(context: Context, url: String, token: String): SyncResult {
    val app = context.applicationContext
    val client = client(app)
    client.connect(url, token)
    val result = run(app)
    if (result.ok) {
      try {
        Push.start(app, client.fetchPushConfig())
        Push.register(app)
      } catch (e: IOException) {
        Log.w(TAG, "push setup unreachable: ${e.message}")
      }
    }
    SyncWork.plan(app)
    return result
  }

  /** At process start: Firebase from the saved setup, local writes trigger a sync, the periodic sync planned. */
  fun start(context: Context) {
    val app = context.applicationContext
    Push.start(app, client(app).settings().push)
    Db.get(app).afterWrites("suzu-sync-writes", SYNCED) {
      val c = client(app)
      if (c.settings().on && c.dirtyCount() > 0) SyncWork.now(app)
    }
    SyncWork.plan(app)
    // Changes a killed process left unsent go out once there is network.
    if (client(app).let { it.settings().on && it.dirtyCount() > 0 }) SyncWork.now(app)
  }
}

/** WorkManager plans: a sync right away (after a local write or a push), and every 15 min when push is off. */
object SyncWork {
  private const val NOW = "sync"
  private const val PERIODIC = "sync-periodic"
  private const val PULL_GAP_MS = 10_000L
  private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

  fun now(context: Context) {
    val request = OneTimeWorkRequestBuilder<SyncWorker>()
      .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
      .setConstraints(online)
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
      .build()
    WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request)
  }

  /**
   * A pull when the widget is used or the app opens, so what the computers
   * changed shows up even without push. At most one per [PULL_GAP_MS], and it
   * never replaces a sync already out (taps come in bursts). Blocking.
   */
  fun pull(context: Context) {
    val settings = Sync.client(context).settings()
    if (!settings.on || !stale(settings.lastAt, System.currentTimeMillis())) return
    val request = OneTimeWorkRequestBuilder<SyncWorker>()
      .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
      .setConstraints(online)
      .build()
    WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
  }

  /** The last good sync is older than the gap, or there is none (or it does not parse). */
  internal fun stale(lastAt: String, now: Long): Boolean {
    val at = runCatching { Instant.parse(lastAt).toEpochMilli() }.getOrNull() ?: return true
    return now - at >= PULL_GAP_MS
  }

  /** The periodic pull runs only while syncing is on and the server has no push to wake the phone. */
  fun plan(context: Context) {
    val settings = Sync.client(context).settings()
    val work = WorkManager.getInstance(context)
    if (settings.on && settings.push == null) {
      val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
      work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    } else {
      work.cancelUniqueWork(PERIODIC)
    }
  }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
    val result = Sync.run(applicationContext)
    when {
      result.ok || result.status == SyncResult.OFF -> Result.success()
      // A refused token stays refused until the token is pasted again.
      result.status == "token" -> Result.failure()
      else -> Result.retry()
    }
  }
}
