package xyz.eaedave.suzu.data

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Row ids are random v4 UUIDs, so rows made on two devices never clash (tasks/Ids.js). */
object Ids {
  val PATTERN = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

  fun newId(): String = UUID.randomUUID().toString()

  /** `what` names the row in the error ("task", "list", "habit"). */
  fun check(id: String?, what: String): String {
    if (id == null || !PATTERN.matches(id)) throw StoreError("$what id is ${json(id)}, expected a UUID")
    return id
  }
}

internal fun json(value: Any?): String = when (value) {
  null -> "null"
  is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
  else -> value.toString()
}

/**
 * Repeat rules, stored as text on the task (tasks/Repeat.js):
 * "daily", "weekdays", "weekly:2,4" (0 = Sunday), "monthly:31", "yearly:02-29".
 * Monthly and yearly keep the day they were set on: the 31st falls on the last
 * day of a short month, Feb 29 on Feb 28 outside leap years.
 */
object Repeat {
  val KINDS = listOf("daily", "weekdays", "weekly", "monthly", "yearly")

  data class Rule(val kind: String, val weekdays: List<Int> = emptyList(), val day: Int = 0, val month: Int = 0)

  fun addDays(key: String, days: Long): String = LocalDate.parse(key).plusDays(days).toString()

  /** 0 = Sunday, as JavaScript's getDay. */
  fun weekdayOf(key: String): Int = LocalDate.parse(key).dayOfWeek.value % 7

  private fun daysInMonth(year: Int, month: Int) = YearMonth.of(year, month + 1).lengthOfMonth()

  private fun invalid(rule: String, expected: String) = StoreError("repeat rule is ${json(rule)}, expected $expected")

  private val WEEKLY = Regex("^[0-6](,[0-6])*$")
  private val YEARLY = Regex("^(\\d{2})-(\\d{2})$")

  fun parse(rule: String): Rule {
    val colon = rule.indexOf(':')
    val kind = if (colon == -1) rule else rule.substring(0, colon)
    val arg = if (colon == -1) "" else rule.substring(colon + 1)
    when (kind) {
      "daily", "weekdays" -> {
        if (arg != "") throw invalid(rule, kind)
        return Rule(kind)
      }
      "weekly" -> {
        val days = if (WEEKLY.matches(arg)) arg.split(",").map { it.toInt() } else emptyList()
        if (days.isEmpty() || days.toSet().size != days.size) throw invalid(rule, "weekly:<distinct weekdays 0-6, comma separated>")
        return Rule(kind, weekdays = days.sorted())
      }
      "monthly" -> {
        val day = arg.trim().toDoubleOrNull()
        if (day == null || day < 1 || day > 31 || day != Math.floor(day)) throw invalid(rule, "monthly:<day 1-31>")
        return Rule(kind, day = day.toInt())
      }
      "yearly" -> {
        val match = YEARLY.matchEntire(arg)
        val month = match?.groupValues?.get(1)?.toInt()?.minus(1) ?: -1
        val dom = match?.groupValues?.get(2)?.toInt() ?: 0
        if (match == null || month < 0 || month > 11 || dom < 1 || dom > daysInMonth(2024, month)) throw invalid(rule, "yearly:<MM-DD>")
        return Rule(kind, month = month, day = dom)
      }
    }
    throw invalid(rule, "one of " + KINDS.joinToString(", "))
  }

  /** The rule for a kind chosen in a menu, anchored on the task's day. */
  fun ruleFor(kind: String, dayKey: String, weekdays: List<Int> = emptyList()): String {
    val date = LocalDate.parse(dayKey)
    return when (kind) {
      "weekly" -> "weekly:" + weekdays.sorted().joinToString(",")
      "monthly" -> "monthly:" + date.dayOfMonth
      "yearly" -> "yearly:" + date.toString().substring(5)
      else -> kind.also { parse(it) }
    }
  }

  fun occursOn(key: String, rule: String): Boolean = occursOn(key, parse(rule))

  fun occursOn(key: String, r: Rule): Boolean {
    val date = LocalDate.parse(key)
    val weekday = date.dayOfWeek.value % 7
    return when (r.kind) {
      "daily" -> true
      "weekdays" -> weekday in 1..5
      "weekly" -> weekday in r.weekdays
      "monthly" -> date.dayOfMonth == minOf(r.day, date.lengthOfMonth())
      else -> date.monthValue - 1 == r.month && date.dayOfMonth == minOf(r.day, date.lengthOfMonth())
    }
  }

  /** The first day after `key` the rule falls on; a year of days covers every rule. */
  fun nextDate(key: String, rule: String): String {
    val r = parse(rule)
    var cursor = key
    repeat(366) {
      cursor = addDays(cursor, 1)
      if (occursOn(cursor, r)) return cursor
    }
    throw invalid(rule, "a rule that falls at least once a year")
  }
}
