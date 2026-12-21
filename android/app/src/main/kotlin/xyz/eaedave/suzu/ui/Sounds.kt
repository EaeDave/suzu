package xyz.eaedave.suzu.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.AudioManager
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Db

/**
 * The plugin's sounds (the .wav files in sounds/, copied in at build), played where the
 * panel plays them: checking a task or a habit step, Won't Do, Delete. They
 * follow the phone's system-sounds volume, so silent mode mutes them; the
 * "sound.on" preference (the panel's key) turns them off.
 */
object Sounds {
  const val ON = "sound.on"
  val COMPLETE = R.raw.complete
  val WONT_DO = R.raw.wont_do
  val DELETE = R.raw.delete

  private val attributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .build()

  /** Off only when turned off; blocking (a database read). */
  fun on(context: Context): Boolean = (Db.get(context).lists.pref(ON) as? JsonPrimitive)?.booleanOrNull != false

  fun setOn(context: Context, on: Boolean) = Db.get(context).lists.setPref(ON, JsonPrimitive(on))

  /**
   * Plays `sound` unless sounds are off; blocking, off the main thread. A
   * sound that fails is skipped: it runs inside receivers and alarms, where a
   * throw kills the app.
   */
  fun play(context: Context, sound: Int) {
    if (!on(context)) return
    val app = context.applicationContext
    val player = MediaPlayer.create(app, sound, attributes, app.getSystemService(AudioManager::class.java).generateAudioSessionId()) ?: return
    player.setOnCompletionListener { it.release() }
    player.setOnErrorListener { it, _, _ -> it.release(); true }
    try {
      player.start()
    } catch (e: IllegalStateException) {
      player.release()
    }
  }
}
