package xyz.eaedave.suzu.data

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HolidayStoreTest : StoreTest() {
  @Test
  fun customHolidays() {
    val h = db.holidays
    expectThrows("empty", "blank name") { h.add("2026-08-15", "  ", true) }
    expectThrows("at most 60", "long name") { h.add("2026-08-15", "a".repeat(61), true) }
    expectThrows("YYYY-MM-DD", "not a date") { h.add("2026-02-30", "x", true) }
    val folga = h.add("2026-08-15", "  Folga   da empresa ", true, "2026-12-01T10:00:00.000Z")
    h.add("2026-03-02", "Ponte", false)
    expect(h.list().joinToString("|") { "${it.day} ${it.name} ${it.yearly}" } == "2026-03-02 Ponte false|2026-08-15 Folga da empresa true", "by month and day, names cleaned: " + h.list())
    h.remove(folga, "2026-12-02T10:00:00.000Z")
    expect(h.list().map { it.name } == listOf("Ponte"), "a removed holiday leaves the list")
    expect(count("SELECT COUNT(*) FROM custom_holidays WHERE id = ? AND deleted_at = '2026-12-02T10:00:00.000Z' AND updated_at = deleted_at", folga) == 1L, "kept as deleted, to sync")
  }

  @Test
  fun options() {
    val h = db.holidays
    expect(h.options() == HolidayOptions(), "national only with commemorative dates by default")
    h.setUf("RJ")
    h.setCity("3302403")
    h.setCommemorative(false)
    h.add("2026-08-15", "Folga", true)
    expect(h.options() == HolidayOptions("RJ", "3302403", false, listOf(CustomDay("2026-08-15", "Folga", true))), "choices kept: " + h.options())
    h.setUf("SP")
    expect(h.options().city == "", "another state clears the city")
    expectThrows("expected one of", "unknown state") { h.setUf("XX") }
  }
}
