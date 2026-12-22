package xyz.eaedave.suzu.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.IntentCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.sync.TAG

/** Where an update is, from the tap on "Update now" until Android swaps the app. */
sealed interface Step {
  /** Nothing going on: the release is on offer. */
  data object Offered : Step

  /** [total] is not known (0 or less) until GitHub answers. */
  data class Downloading(val bytes: Long = 0, val total: Long = 0) : Step

  data object Installing : Step

  /** Android wants the person's yes: [screen] is its question. */
  data class Confirming(val screen: Intent) : Step

  data class Failed(@StringRes val why: Int) : Step
}

/**
 * Downloads the release on offer and hands it to Android to install over the
 * app. Android checks the file: one that is broken, of another app or not
 * signed with this app's key is refused. Play Protect may stop an app that
 * asks for the install permission, so the sheet keeps the browser as a way out.
 */
object Installer {
  private const val WORK = "update"
  private const val TRIES = 3

  /** The APK and Android's own copy of it, about 28 MB each. */
  private const val ROOM = 80L shl 20

  private val state = MutableStateFlow<Step>(Step.Offered)
  val step: StateFlow<Step> = state.asStateFlow()

  // A canceled run may still be letting go of the file.
  private val running = Mutex()

  /** Runs as a job, so leaving the app does not stop it. */
  fun start(context: Context) {
    state.value = Step.Downloading()
    val job = OneTimeWorkRequestBuilder<InstallWorker>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
    WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, job)
  }

  /** What came is kept, to go on from it. */
  fun cancel(context: Context) {
    WorkManager.getInstance(context).cancelUniqueWork(WORK)
    state.value = Step.Offered
  }

  fun fail(@StringRes why: Int) {
    state.value = Step.Failed(why)
  }

  /** The person saw the error: the release is on offer again. */
  fun forgetFailure() = state.update { if (it is Step.Failed) Step.Offered else it }

  /**
   * The whole job, which can start again from any point: Android may stop it
   * halfway, and after the swap it comes back in the new version, with nothing
   * left to do.
   */
  internal suspend fun run(context: Context, waitMs: Long = 1000): Unit = withContext(Dispatchers.IO) {
    running.withLock {
      try {
        val release = Updates.known(context)
        if (release == null) {
          state.value = Step.Offered
          return@withLock
        }
        val apk = apk(context, release.version)
        state.value = Step.Downloading()
        // What another version left makes room for this one.
        folder(context).listFiles()?.forEach { if (!it.name.startsWith(apk.name)) it.delete() }
        download(release.url, apk, waitMs)
        ensureActive()
        // Canceled with the last bytes: the sheet offers again before the job hears of it.
        val now = state.value
        if (now !is Step.Downloading || !state.compareAndSet(now, Step.Installing)) return@withLock
        handOver(context, apk)
      } catch (e: CancellationException) {
        state.value = Step.Offered
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "update", e)
        fail(
          when {
            e !is IOException -> R.string.update_failed
            // Android throws it for a session it has no room for.
            state.value == Step.Installing || folder(context).usableSpace < ROOM -> R.string.update_no_space
            else -> R.string.update_offline
          },
        )
      }
    }
  }

  /** Brings [url] to [file]; a connection that drops is tried again, going on from what came. */
  private suspend fun download(url: String, file: File, waitMs: Long) {
    var tries = 0
    while (!file.exists()) {
      try {
        piece(url, file)
      } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        if (++tries == TRIES) throw e
        delay(tries * waitMs)
      }
    }
  }

  private suspend fun piece(url: String, file: File) {
    val part = File("$file.part")
    part.parentFile!!.mkdirs()
    val have = part.length()
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 15_000
      connection.readTimeout = 15_000
      connection.setRequestProperty("Accept-Encoding", "identity")
      if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
      val code = connection.responseCode
      // Nothing after what is here: it is not the start of this file.
      if (code == 416) part.delete()
      if (code != 200 && code != 206) throw IOException("GitHub answered $code")
      var bytes = if (code == 206) have else 0
      val total = bytes + connection.contentLengthLong
      FileOutputStream(part, code == 206).use { out ->
        connection.inputStream.use { input ->
          val buffer = ByteArray(1 shl 16)
          while (true) {
            val n = input.read(buffer)
            currentCoroutineContext().ensureActive()
            if (n < 0) break
            out.write(buffer, 0, n)
            bytes += n
            state.update { if (it is Step.Downloading) Step.Downloading(bytes, total) else it }
          }
        }
      }
      if (bytes < total) throw IOException("cut short at $bytes of $total bytes")
    } finally {
      connection.disconnect()
    }
    if (!part.renameTo(file)) throw IOException("could not rename $part")
  }

  private fun handOver(context: Context, apk: File) {
    val installer = context.packageManager.packageInstaller
    val id = installer.createSession(
      SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(apk.length())
        // Once allowed to install, an app may update itself without a question each time.
        setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
      },
    )
    try {
      installer.openSession(id).use { session ->
        session.openWrite("suzu.apk", 0, apk.length()).use { out ->
          apk.inputStream().use { it.copyTo(out) }
          session.fsync(out)
        }
        // Mutable: Android writes its answer in it.
        val answer = PendingIntent.getBroadcast(
          context, id, Intent(context, InstallReceiver::class.java),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        session.commit(answer.intentSender)
      }
    } catch (e: Exception) {
      installer.abandonSession(id)
      throw e
    }
  }

  /** What Android said of the install; its yes ends this process, so it changes nothing here. */
  internal fun answered(context: Context, answer: Intent) {
    val status = answer.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    val message = answer.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
    Log.i(TAG, "update: install answered $status $message")
    val screen = IntentCompat.getParcelableExtra(answer, Intent.EXTRA_INTENT, Intent::class.java)
    when {
      status == PackageInstaller.STATUS_SUCCESS -> Unit
      status == PackageInstaller.STATUS_PENDING_USER_ACTION && screen != null -> state.value = Step.Confirming(screen)
      // Play Protect's no comes as "aborted", as the person's does; only the message tells them apart.
      status == PackageInstaller.STATUS_FAILURE_BLOCKED || "VERIFICATION" in message -> fail(R.string.update_blocked)
      status == PackageInstaller.STATUS_FAILURE_ABORTED -> state.value = Step.Offered
      status == PackageInstaller.STATUS_FAILURE_STORAGE -> fail(R.string.update_no_space)
      else -> {
        // The file is no good: trying again brings another.
        folder(context).deleteRecursively()
        fail(R.string.update_failed)
      }
    }
  }

  /** The new version's first run. Android closed the app to put it in, so it says it is there, when it came from here. */
  internal fun replaced(context: Context) {
    val version = Updates.installed(context).orEmpty()
    val fromHere = apk(context, version).exists()
    folder(context).deleteRecursively()
    if (fromHere) UpdateNotice.installed(context, version)
  }

  private fun folder(context: Context) = File(context.cacheDir, "update")

  // Named by its numbers only: a release's version is outside input and must not lead out of the folder.
  private fun apk(context: Context, version: String) = File(folder(context), "${Updates.numbers(version)?.joinToString(".")}.apk")
}

class InstallWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    Installer.run(applicationContext)
    return Result.success()
  }
}

/** Android's answer to an install, and the word that the app was replaced. */
class InstallReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Installer.replaced(context) else Installer.answered(context, intent)
  }
}
