package xyz.eaedave.suzu.update

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import xyz.eaedave.suzu.data.Db

/** A release on GitHub: its version, the "- " lines of its notes, where to download its APK. */
data class Release(val version: String, val notes: List<String>, val url: String)

/**
 * The app does not install anything (an app that installs itself is flagged as
 * harmful by Play Protect): it offers the newest release, and its button opens the
 * APK in the browser, where Android asks to install it.
 */
object Updates {
  const val LATEST_URL = "https://api.github.com/repos/EaeDave/suzu/releases/latest"

  /** How long a check holds: GitHub answers 60 requests an hour per address without a login. */
  const val EVERY_MS = 6 * 60 * 60 * 1000L

  private const val CHECKED = "update.checked"
  private const val SKIPPED = "update.skipped"
  private const val MAX_NOTES = 5

  /**
   * The release in GitHub's JSON, or null when it is not one (malformed, no
   * version tag, a link outside GitHub): it comes from the network.
   */
  fun parse(json: String): Release? = try {
    val release = Json.parseToJsonElement(json).jsonObject
    val version = release.text("tag_name")?.removePrefix("v")?.takeIf { numbers(it) != null }
    val apk = (release["assets"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { it.text("name")?.endsWith(".apk") == true }
    val url = (apk?.text("browser_download_url") ?: release.text("html_url"))?.takeIf { it.startsWith("https://github.com/") }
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
   * Blocking (network and database): the release to offer now, or null. GitHub is
   * asked at most every [EVERY_MS]; no network or an odd answer is no offer, never a throw.
   */
  fun pending(context: Context, url: String = LATEST_URL, now: Long = System.currentTimeMillis()): Release? {
    val installed = installed(context) ?: return null
    val prefs = Db.get(context).lists
    val checked = prefs.pref(CHECKED) as? JsonObject
    // Only GitHub's answer is kept: another address (a debug build trying the sheet) is asked each time.
    val github = url == LATEST_URL
    val fresh = github && checked != null && now - ((checked["at"] as? JsonPrimitive)?.longOrNull ?: 0L) < EVERY_MS
    val latest = if (fresh) checked!!.release() else {
      val body = fetch(url) ?: return null
      parse(body).also { if (github) prefs.setPref(CHECKED, stored(it, now)) }
    }
    return toOffer(installed, latest, (prefs.pref(SKIPPED) as? JsonPrimitive)?.contentOrNull)
  }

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

  private fun stored(release: Release?, at: Long): JsonObject {
    val fields = mutableMapOf<String, JsonElement>("at" to JsonPrimitive(at))
    if (release != null) {
      fields["version"] = JsonPrimitive(release.version)
      fields["url"] = JsonPrimitive(release.url)
      fields["notes"] = JsonArray(release.notes.map { JsonPrimitive(it) })
    }
    return JsonObject(fields)
  }

  private fun JsonObject.release(): Release? {
    val version = text("version") ?: return null
    val url = text("url") ?: return null
    val notes = (this["notes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    return Release(version, notes, url)
  }

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
