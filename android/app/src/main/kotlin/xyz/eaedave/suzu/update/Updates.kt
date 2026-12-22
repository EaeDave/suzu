package xyz.eaedave.suzu.update

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import xyz.eaedave.suzu.data.Db

/** A release on GitHub: its version, the "- " lines of its notes, where to download its APK. */
data class Release(val version: String, val notes: List<String>, val url: String)

/** What a check found: the installed version, a release newer than it (or null), and whether GitHub answered now. */
data class Status(val installed: String, val newer: Release?, val answered: Boolean)

/** Finds the newest release and tells of it once; [Installer] puts it in. */
object Updates {
  const val LATEST_URL = "https://api.github.com/repos/EaeDave/suzu/releases/latest"

  /** Where a release and its APK live; a link to anywhere else is refused, or one that climbs out of it (".." or "%2e%2e"). */
  private val HOME = Regex("https://github\\.com/EaeDave/suzu/(?!.*\\.\\.)[\\w./-]+")

  /** Coming back to the open app asks again only after this long; opening it always asks. */
  const val AGAIN_MS = 5 * 60 * 1000L

  private const val LATEST = "update.checked"
  private const val NOTIFIED = "update.notified"
  private const val SKIPPED = "update.skipped"
  private const val MAX_NOTES = 5

  /** Held while keeping or telling of a release, so a sync and the open app never cross. */
  private val telling = Any()

  /**
   * The release in GitHub's JSON, or null when it is not one (malformed, no
   * version tag, a link outside GitHub): it comes from the network.
   */
  fun parse(json: String): Release? = try {
    val release = Json.parseToJsonElement(json).jsonObject
    val version = release.text("tag_name")?.removePrefix("v")?.takeIf { numbers(it) != null }
    val apk = (release["assets"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { it.text("name")?.endsWith(".apk") == true }
    val url = (apk?.text("browser_download_url") ?: release.text("html_url"))?.takeIf { HOME.matches(it) }
    val notes = release.text("body").orEmpty().lines().map { it.trim() }.filter { it.startsWith("- ") }.map { it.drop(2).trim() }.take(MAX_NOTES)
    if (version == null || url == null) null else Release(version, notes, url)
  } catch (_: IllegalArgumentException) {
    // Not JSON, or a field of another type.
    null
  }

  /** "0.1.10" is [0, 1, 10]; a suffix after "-" (0.1.3-rc) is left out; null when it is not a version. */
  fun numbers(version: String): List<Int>? = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }

  fun isNewer(installed: String, latest: String): Boolean {
    val have = numbers(installed) ?: return false
    val offered = numbers(latest) ?: return false
    for (i in 0 until maxOf(have.size, offered.size)) {
      val a = have.getOrElse(i) { 0 }
      val b = offered.getOrElse(i) { 0 }
      if (a != b) return b > a
    }
    return false
  }

  /** The release to offer: newer than the installed one and not skipped. */
  fun toOffer(installed: String, latest: Release?, skipped: String?): Release? =
    latest?.takeIf { isNewer(installed, it.version) && it.version != skipped }

  /**
   * Blocking (network and database): asks GitHub for the newest release. With no
   * answer (offline, rate limited, odd) the last one known still counts, from an
   * earlier check or from the server. Never throws.
   */
  fun check(context: Context, url: String = LATEST_URL): Status {
    val asked = fetch(url)?.let { parse(it) }
    if (asked != null) synchronized(telling) { Db.get(context).lists.setPref(LATEST, stored(asked)) }
    return Status(installed(context).orEmpty(), known(context), asked != null)
  }

  /** Blocking (database): the last release heard of, while it is newer than the installed version. */
  fun known(context: Context): Release? =
    (Db.get(context).lists.pref(LATEST) as? JsonObject)?.release()?.takeIf { isNewer(installed(context).orEmpty(), it.version) }

  /** Blocking: the release to offer without being asked, or null: newer and not skipped. */
  fun pending(context: Context, url: String = LATEST_URL): Release? = offer(context, check(context, url))

  fun offer(context: Context, status: Status): Release? = toOffer(status.installed, status.newer, skipped(context))

  /**
   * Blocking: a release the server told of. Kept for [check], and one notice per
   * version while it is newer and not skipped; without the notification
   * permission it stays to be told.
   */
  fun announce(context: Context, json: String): Unit = synchronized(telling) {
    val prefs = Db.get(context).lists
    val release = toOffer(installed(context).orEmpty(), parse(json), skipped(context)) ?: return@synchronized
    // The server looks at GitHub now and then: the newer one this phone heard of from GitHub itself stands.
    if (known(context)?.let { isNewer(release.version, it.version) } == true) return@synchronized
    prefs.setPref(LATEST, stored(release))
    if ((prefs.pref(NOTIFIED) as? JsonPrimitive)?.contentOrNull == release.version) return@synchronized
    if (UpdateNotice.show(context, release)) told(context, release.version)
  }

  /** The open app says it itself: no notice for this version anymore, and the one showing goes. */
  fun shownInApp(context: Context, newer: Release?) = synchronized(telling) {
    newer?.let { told(context, it.version) }
    UpdateNotice.cancel(context)
  }

  private fun told(context: Context, version: String) = Db.get(context).lists.setPref(NOTIFIED, JsonPrimitive(version))

  private fun skipped(context: Context): String? = (Db.get(context).lists.pref(SKIPPED) as? JsonPrimitive)?.contentOrNull

  fun installed(context: Context): String? = context.packageManager.getPackageInfo(context.packageName, 0).versionName

  /** "Skip this version": offered again only by a newer one. */
  fun skip(context: Context, version: String) = Db.get(context).lists.setPref(SKIPPED, JsonPrimitive(version))

  /** The body of a 200, or null (offline, rate limited, no release yet). */
  private fun fetch(url: String): String? = try {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 10_000
      connection.readTimeout = 10_000
      connection.setRequestProperty("Accept", "application/vnd.github+json")
      if (connection.responseCode == 200) connection.inputStream.use { it.readBytes().decodeToString() } else null
    } finally {
      connection.disconnect()
    }
  } catch (_: IOException) {
    null
  }

  private fun stored(release: Release) = JsonObject(
    mapOf(
      "version" to JsonPrimitive(release.version),
      "url" to JsonPrimitive(release.url),
      "notes" to JsonArray(release.notes.map { JsonPrimitive(it) }),
    ),
  )

  private fun JsonObject.release(): Release? {
    val version = text("version") ?: return null
    val url = text("url") ?: return null
    val notes = (this["notes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    return Release(version, notes, url)
  }

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
