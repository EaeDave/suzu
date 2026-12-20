package xyz.eaedave.suzu.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.serialization.json.JsonPrimitive
import xyz.eaedave.suzu.data.Db

/**
 * Push through Firebase, set up at run time from the server's GET /config: the
 * APK carries no google-services.json, so one build works with any server.
 * The server only sends {"t":"sync"}; the phone then syncs.
 */
object Push {
  private const val SENT = "push.sent"
  /** A copy of the server's push setup (public app ids, no secret), so the process start reads no database. */
  private const val SAVED = "push"
  private val worker = Executors.newSingleThreadExecutor()
  private val queued = AtomicBoolean()

  /** Starts Firebase with `config`; nothing when the server has no push. */
  fun start(context: Context, config: PushConfig?) {
    save(context, config)
    if (config == null) return
    val existing = FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
    if (existing != null) {
      if (existing.options.projectId == config.projectId && existing.options.applicationId == config.appId) return
      existing.delete()
    }
    val options = FirebaseOptions.Builder()
      .setProjectId(config.projectId)
      .setApplicationId(config.appId)
      .setApiKey(config.apiKey)
      .setGcmSenderId(config.senderId)
      .build()
    FirebaseApp.initializeApp(context, options)
  }

  private fun prefs(context: Context) = context.getSharedPreferences(SAVED, Context.MODE_PRIVATE)

  private fun save(context: Context, config: PushConfig?) {
    val edit = prefs(context).edit().clear()
    if (config != null) {
      edit.putString("projectId", config.projectId).putString("appId", config.appId)
        .putString("apiKey", config.apiKey).putString("senderId", config.senderId)
    }
    edit.apply()
  }

  /** At process start, on the main thread: Firebase from the saved copy, before a push reaches PushService. */
  fun startSaved(context: Context) {
    val p = prefs(context)
    val projectId = p.getString("projectId", null) ?: return
    start(context, PushConfig(projectId, p.getString("appId", "")!!, p.getString("apiKey", "")!!, p.getString("senderId", "")!!))
  }

  /** [register] off the sync's thread, so waiting for a token never holds a sync; one at a time. */
  fun registerLater(context: Context) {
    if (!queued.compareAndSet(false, true)) return
    worker.execute {
      queued.set(false)
      register(context)
    }
  }

  /**
   * Blocking: tells the server this phone's FCM token, at most once a day.
   * Failures wait for the next sync, which calls this again.
   */
  fun register(context: Context) {
    val client = Sync.client(context)
    val settings = client.settings()
    val config = settings.push ?: return
    try {
      start(context, config)
      // shortcut: registration tokens are deprecated for Firebase Installation IDs (register()/onRegistered);
      // the server's /devices and FCM send take tokens, so both move together when tokens stop working.
      @Suppress("DEPRECATION")
      val token = Tasks.await(FirebaseMessaging.getInstance().token, 30, TimeUnit.SECONDS)
      val lists = Db.get(context).lists
      // Sent again once a day, so a server that lost it (rebuilt, or pruned it) gets it back.
      val sent = "${settings.url} $token ${java.time.LocalDate.now()}"
      if ((lists.pref(SENT) as? JsonPrimitive)?.content == sent) return
      if (client.registerDevice(token)) {
        lists.setPref(SENT, JsonPrimitive(sent))
        Log.i(TAG, "push: device registered")
      }
    } catch (e: IOException) {
      Log.w(TAG, "push: register failed: ${e.message}")
    } catch (e: ExecutionException) {
      Log.w(TAG, "push: no FCM token: ${e.cause?.message}")
    } catch (e: TimeoutException) {
      Log.w(TAG, "push: no FCM token in time")
    } catch (e: IllegalStateException) {
      Log.w(TAG, "push: Firebase not ready: ${e.message}")
    }
  }

  /** A new FCM token must reach the server again. */
  internal fun forget(context: Context) {
    Db.get(context).lists.setPref(SENT, JsonPrimitive(""))
  }
}

class PushService : FirebaseMessagingService() {
  override fun onMessageReceived(message: RemoteMessage) {
    if (message.data["t"] != "sync") return
    Log.i(TAG, "push: sync")
    SyncWork.now(this)
  }

  @Suppress("OVERRIDE_DEPRECATION")
  override fun onNewToken(token: String) {
    Log.i(TAG, "push: new token")
    Push.forget(this)
    SyncWork.now(this)
  }
}
