package xyz.eaedave.suzu.data

import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** A holiday of the user's own, as kept in custom_holidays. */
data class CustomHoliday(val id: String, val day: String, val name: String, val yearly: Boolean)

/** The user's own holidays (synced) and the device's holiday choices (prefs). */
class HolidayStore internal constructor(private val db: Db) {
  companion object {
    const val MAX_NAME = 60
    private val SPACES = Regex("[\\s\\p{Zs}\\u2028\\u2029\\uFEFF]+")

    fun cleanName(name: String?): String {
      val text = (name ?: "").replace(SPACES, " ").trim()
      if (text == "") throw StoreError("holiday name is empty, expected some text")
      if (text.length > MAX_NAME) throw StoreError("holiday name has ${text.length} characters, expected at most $MAX_NAME")
      return text
    }

    fun checkDay(day: String?): String {
      val ok = day != null && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(day) &&
        try { LocalDate.parse(day); true } catch (_: DateTimeParseException) { false }
      if (!ok) throw StoreError("holiday day is ${json(day)}, expected a date as YYYY-MM-DD")
      return day!!
    }
  }

  /** Every holiday of the user's own in use, by month and day. */
  fun list(): List<CustomHoliday> = db.read { tx ->
    tx.rows("SELECT id, day, name, yearly FROM custom_holidays WHERE deleted_at IS NULL ORDER BY substr(day, 6), day, rowid")
      .map { CustomHoliday(it["id"].str()!!, it["day"].str()!!, it["name"].str()!!, (it["yearly"] as? Number)?.toInt() == 1) }
  }

  fun add(day: String, name: String, yearly: Boolean, now: String? = null): String {
    val date = checkDay(day)
    val text = cleanName(name)
    val id = Ids.newId()
    val stamp = nowIso(now)
    db.write { tx ->
      tx.exec("INSERT INTO custom_holidays (id, day, name, yearly, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)", id, date, text, if (yearly) 1 else 0, stamp, stamp)
    }
    return id
  }

  /** Marked deleted, so the deletion can sync. */
  fun remove(id: String, now: String? = null) {
    val key = Ids.check(id, "holiday")
    val stamp = nowIso(now)
    db.write { tx -> tx.exec("UPDATE custom_holidays SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", stamp, stamp, key) }
  }

  /** The device's state, city and commemorative choice, with the user's own holidays. */
  fun options(): HolidayOptions {
    val text = { key: String -> (db.lists.pref(key) as? JsonPrimitive)?.contentOrNull ?: "" }
    return HolidayOptions(
      uf = text(Holidays.UF),
      city = text(Holidays.CITY),
      commemorative = (db.lists.pref(Holidays.COMMEMORATIVE) as? JsonPrimitive)?.booleanOrNull != false,
      custom = list().map { CustomDay(it.day, it.name, it.yearly) },
    )
  }

  /** A new state ("" for national only) clears the city. */
  fun setUf(uf: String) {
    if (uf != "" && uf !in Holidays.STATES) throw StoreError("state is ${json(uf)}, expected one of ${Holidays.STATES.joinToString(", ")}")
    db.lists.setPref(Holidays.UF, JsonPrimitive(uf))
    db.lists.setPref(Holidays.CITY, JsonPrimitive(""))
  }

  fun setCity(city: String) = db.lists.setPref(Holidays.CITY, JsonPrimitive(city))

  fun setCommemorative(on: Boolean) = db.lists.setPref(Holidays.COMMEMORATIVE, JsonPrimitive(on))
}
