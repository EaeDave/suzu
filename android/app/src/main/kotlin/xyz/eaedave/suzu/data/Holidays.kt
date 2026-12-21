package xyz.eaedave.suzu.data

import android.content.Context
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One rule of br.json (holidays/build/build.py documents the keys). */
class HolidayRule(
  val n: String,
  val t: String,
  val d: String?,
  val e: Int?,
  val w: List<Int>?,
  val y: String?,
  val de: Int?,
  val ate: Int?,
  val ex: List<Int>,
  val h: String,
  val m: Int,
  val lei: String,
  val url: String,
)

/** br.json parsed: the rules of the country, of each state and of each town (by IBGE code), and the towns. */
class HolidayData(
  val nacional: List<HolidayRule>,
  val estados: Map<String, List<HolidayRule>>,
  val cidades: Map<String, List<HolidayRule>>,
  /** [code, name, UF], sorted by UF then name. */
  val municipios: List<Triple<String, String, String>>,
) {
  companion object {
    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun rules(array: JsonArray?): List<HolidayRule> = array.orEmpty().map {
      val r = it.jsonObject
      HolidayRule(
        n = r.text("n")!!, t = r.text("t")!!, d = r.text("d"), e = r["e"]?.jsonPrimitive?.int,
        w = r["w"]?.jsonArray?.map { v -> v.jsonPrimitive.int }, y = r.text("y"),
        de = r["de"]?.jsonPrimitive?.intOrNull, ate = r["ate"]?.jsonPrimitive?.intOrNull,
        ex = r["ex"]?.jsonArray?.map { v -> v.jsonPrimitive.int }.orEmpty(), h = r.text("h") ?: "",
        m = r["m"]?.jsonPrimitive?.intOrNull ?: 0, lei = r.text("lei") ?: "", url = r.text("url") ?: "",
      )
    }

    fun parse(text: String): HolidayData {
      val o = Json.parseToJsonElement(text).jsonObject
      return HolidayData(
        rules(o["nacional"]?.jsonArray),
        o["estados"]!!.jsonObject.mapValues { rules(it.value.jsonArray) },
        o["cidades"]!!.jsonObject.mapValues { rules(it.value.jsonArray) },
        o["municipios"]!!.jsonArray.map { val t = it.jsonArray; Triple(t[0].jsonPrimitive.content, t[1].jsonPrimitive.content, t[2].jsonPrimitive.content) },
      )
    }
  }
}

/** A holiday or date on a day. kind: holiday | optional | commemorative; scope: national | state | city | mine. */
data class HolidayEntry(
  val name: String,
  val kind: String,
  val scope: String,
  val law: String,
  val url: String,
  /** "<14:00" until, ">13:00" from, "" the whole day. */
  val period: String,
  /** Drawn on the calendar (city commemoratives only show in the day's lines). */
  val marked: Boolean,
)

/** A holiday of the user's own: `day` "YYYY-MM-DD", every year on its month and day when `yearly`. */
data class CustomDay(val day: String, val name: String, val yearly: Boolean)

/** The device's choices: `city` is an IBGE code as text, "" for none. */
data class HolidayOptions(
  val uf: String = "",
  val city: String = "",
  val commemorative: Boolean = true,
  val custom: List<CustomDay> = emptyList(),
)

/**
 * Holidays and commemorative dates for a day, from the rules in br.json: a
 * one-to-one port of holidays/Holidays.js (change both together).
 */
object Holidays {
  const val UF = "holidays.uf"
  const val CITY = "holidays.city"
  const val COMMEMORATIVE = "holidays.commemorative"

  val STATES = listOf(
    "AC", "AL", "AM", "AP", "BA", "CE", "DF", "ES", "GO", "MA", "MG", "MS", "MT", "PA", "PB", "PE", "PI", "PR",
    "RJ", "RN", "RO", "RR", "RS", "SC", "SE", "SP", "TO",
  )

  private val KIND = mapOf("f" to "holiday", "p" to "optional", "c" to "commemorative")
  private val STRENGTH = mapOf("holiday" to 3, "optional" to 2, "commemorative" to 1)
  private val REACH = mapOf("mine" to 4, "city" to 3, "state" to 2, "national" to 1)

  @Volatile private var loaded: HolidayData? = null

  /** br.json from the app's assets, read once; blocking: never on the main thread. */
  fun data(context: Context): HolidayData = loaded ?: synchronized(this) {
    loaded ?: HolidayData.parse(context.assets.open("br.json").bufferedReader().use { it.readText() }).also { loaded = it }
  }

  private fun keyOf(y: Int, m: Int, d: Int) = "%04d-%02d-%02d".format(y, m, d)

  /** Easter Sunday (Gregorian, anonymous algorithm) as [month, day]. */
  fun easter(year: Int): Pair<Int, Int> {
    val a = year % 19; val b = year / 100; val c = year % 100
    val d = b / 4; val e = b % 4; val f = (b + 8) / 25
    val g = (b - f + 1) / 3; val h = (19 * a + b - d - g + 15) % 30
    val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7
    val m = (a + 11 * h + 22 * l) / 451
    return (h + l - 7 * m + 114) / 31 to ((h + l - 7 * m + 114) % 31) + 1
  }

  /** The nth (1-5, or -1 for the last) weekday (0 = Sunday) of a month; null when the month has no such day. */
  private fun nthWeekday(year: Int, month: Int, weekday: Int, nth: Int): String? {
    val ym = YearMonth.of(year, month)
    val days = ym.lengthOfMonth()
    if (nth > 0) {
      val first = ym.atDay(1).dayOfWeek.value % 7
      val day = 1 + (weekday - first + 7) % 7 + (nth - 1) * 7
      return if (day <= days) keyOf(year, month, day) else null
    }
    val lastDay = ym.atDay(days).dayOfWeek.value % 7
    return keyOf(year, month, days - (lastDay - weekday + 7) % 7)
  }

  /** The day a rule falls on in a year, or null. */
  private fun dayOf(rule: HolidayRule, year: Int): String? {
    if ((rule.de != null && rule.de != 0 && year < rule.de) || (rule.ate != null && rule.ate != 0 && year > rule.ate)) return null
    if (year in rule.ex) return null
    if (rule.y != null) return if (rule.y.take(4).toIntOrNull() == year) rule.y else null
    if (rule.d != null) return monthDay(rule.d, year)
    if (rule.e != null) {
      val (m, d) = easter(year)
      return LocalDate.of(year, m, d).plusDays(rule.e.toLong()).toString()
    }
    if (rule.w != null) return nthWeekday(year, rule.w[0], rule.w[1], rule.w[2])
    return null
  }

  /** "MM-DD" in a year; 02-29 only in leap years, nonsense is null. */
  private fun monthDay(md: String, year: Int): String? {
    val parts = md.split("-").map { it.toIntOrNull() ?: return null }
    if (parts.size != 2 || parts[0] !in 1..12) return null
    return if (YearMonth.of(year, parts[0]).isValidDay(parts[1])) keyOf(year, parts[0], parts[1]) else null
  }

  private val MARKS = Regex("[\\u0300-\\u036f]")
  private fun plain(s: String) = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

  // Two entries on one day name the same thing when one name holds the other
  // ("Carnaval" and "Terça-feira de Carnaval"); the stronger kind, then the
  // nearer scope, stays.
  private fun sameThing(a: HolidayEntry, b: HolidayEntry): Boolean {
    val x = plain(a.name); val y = plain(b.name)
    return x.contains(y) || y.contains(x)
  }

  private fun better(a: HolidayEntry, b: HolidayEntry): Boolean {
    if (STRENGTH[a.kind] != STRENGTH[b.kind]) return STRENGTH[a.kind]!! > STRENGTH[b.kind]!!
    return REACH[a.scope]!! > REACH[b.scope]!!
  }

  private fun entryOf(rule: HolidayRule, scope: String) =
    HolidayEntry(rule.n, KIND[rule.t] ?: "commemorative", scope, rule.lei, rule.url, rule.h, rule.t != "c" || rule.m == 1)

  // Years already worked out for the current data and options (the calendar shows days of two years around New Year).
  private var cacheKey: Pair<HolidayData?, HolidayOptions>? = null
  private var cacheYears = HashMap<Int, Map<String, List<HolidayEntry>>>()

  /** Every entry of a year, by day key, sorted strongest first. */
  @Synchronized
  fun yearOf(data: HolidayData?, year: Int, options: HolidayOptions): Map<String, List<HolidayEntry>> {
    val key = data to options
    if (cacheKey != key) {
      cacheKey = key
      cacheYears = HashMap()
    }
    cacheYears[year]?.let { return it }
    val days = LinkedHashMap<String, MutableList<HolidayEntry>>()
    fun add(day: String?, entry: HolidayEntry) {
      if (day == null) return
      if (entry.kind == "commemorative" && !options.commemorative) return
      val list = days.getOrPut(day) { ArrayList() }
      for (i in list.indices) {
        if (sameThing(list[i], entry)) {
          if (better(entry, list[i])) list[i] = entry
          return
        }
      }
      list.add(entry)
    }
    fun addRules(rules: List<HolidayRule>?, scope: String) = rules?.forEach { add(dayOf(it, year), entryOf(it, scope)) }
    if (data != null) {
      addRules(data.nacional, "national")
      if (options.uf != "") addRules(data.estados[options.uf], "state")
      if (options.city != "") addRules(data.cidades[options.city], "city")
    }
    for (c in options.custom) {
      val day = if (c.yearly) monthDay(c.day.drop(5), year) else if (c.day.take(4).toIntOrNull() == year) c.day else null
      add(day, HolidayEntry(c.name, "holiday", "mine", "", "", "", true))
    }
    for (list in days.values) list.sortWith { a, b -> if (better(a, b)) -1 else if (better(b, a)) 1 else 0 }
    cacheYears[year] = days
    return days
  }

  /** The entries of one day ("YYYY-MM-DD"), strongest first. */
  fun entriesOn(data: HolidayData?, dayKey: String, options: HolidayOptions): List<HolidayEntry> =
    dayKey.take(4).toIntOrNull()?.let { yearOf(data, it, options)[dayKey] }.orEmpty()

  /** What the calendar draws on a day: "holiday" (filled dot, bold number), "ring" (an optional day off or a marked commemorative date) or "". */
  fun markOf(entries: List<HolidayEntry>): String {
    var ring = false
    for (e in entries) {
      if (e.kind == "holiday") return "holiday"
      if (e.marked) ring = true
    }
    return if (ring) "ring" else ""
  }

  /** The towns of a state, [code, name], in name order (br.json keeps them so). */
  fun townsOf(data: HolidayData?, uf: String): List<Pair<String, String>> =
    data?.municipios.orEmpty().filter { it.third == uf }.map { it.first to it.second }
}
