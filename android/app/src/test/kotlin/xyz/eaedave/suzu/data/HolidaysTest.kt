package xyz.eaedave.suzu.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The shared expected results of holidays/Holidays.js, with the real br.json. */
class HolidaysTest {
  private val data = HolidayData.parse(File("../../holidays/br.json").readText())
  private val macae = HolidayOptions(uf = "RJ", city = "3302403", commemorative = true)

  private fun on(day: String, options: HolidayOptions = macae) = Holidays.entriesOn(data, day, options)
  private fun first(day: String) = on(day).first().let { Triple(it.kind, it.name, it.scope) }

  @Test
  fun macae2026() {
    assertEquals(Triple("holiday", "Sexta-feira Santa", "city"), first("2026-04-03"))
    assertEquals(Triple("holiday", "Corpus Christi", "city"), first("2026-06-04"))
    assertEquals(Triple("holiday", "São João Batista", "city"), first("2026-06-24"))
    assertEquals(Triple("holiday", "Santa Marta e Aniversário de Macaé", "city"), first("2026-07-29"))
    assertEquals(Triple("holiday", "Dia de São Jorge", "state"), first("2026-04-23"))
    assertEquals(Triple("holiday", "Terça-feira de Carnaval", "state"), first("2026-02-17"))
    val carnaval = on("2026-02-16")
    assertEquals(listOf(Triple("optional", "Segunda-feira de Carnaval", "city")), carnaval.map { Triple(it.kind, it.name, it.scope) })
    val june12 = on("2026-06-12")
    // Same kind: the nearer scope first.
    assertEquals(listOf(Triple("Dia Municipal do Pedal Azul", "city", false), Triple("Dia dos Namorados", "national", true)), june12.map { Triple(it.name, it.scope, it.marked) })
    assertEquals("ring", Holidays.markOf(june12))
    assertEquals(listOf("holiday:Nossa Senhora Aparecida", "commemorative:Dia das Crianças"), on("2026-10-12").map { it.kind + ":" + it.name })
    assertEquals("holiday", Holidays.markOf(on("2026-06-24")))
  }

  @Test
  fun macae2027() {
    assertEquals("Sexta-feira Santa", first("2027-03-26").second)
    assertEquals("Corpus Christi", first("2027-05-27").second)
    assertEquals("Terça-feira de Carnaval", first("2027-02-09").second)
    assertEquals(Triple("optional", "Carnaval", "national"), first("2027-02-08"))
    assertEquals(Triple("optional", "Dia do Servidor Público federal", "national"), first("2027-10-28"))
  }

  @Test
  fun easterAndCustom() {
    assertEquals(4 to 20, Holidays.easter(2025))
    assertEquals(4 to 5, Holidays.easter(2026))
    assertEquals(3 to 28, Holidays.easter(2027))
    val yearly = macae.copy(custom = listOf(CustomDay("2026-08-15", "Folga da empresa", true)))
    assertEquals(Triple("holiday", "Folga da empresa", "mine"), on("2027-08-15", yearly).first().let { Triple(it.kind, it.name, it.scope) })
    val once = macae.copy(custom = listOf(CustomDay("2026-08-15", "Folga da empresa", false)))
    assertEquals("Folga da empresa", on("2026-08-15", once).first().name)
    assertEquals(emptyList<HolidayEntry>(), on("2027-08-15", once).filter { it.scope == "mine" })
  }

  @Test
  fun commemorativeOffAndTowns() {
    assertEquals(listOf("Nossa Senhora Aparecida"), on("2026-10-12", macae.copy(commemorative = false)).map { it.name })
    assertEquals("", Holidays.markOf(on("2026-06-12", macae.copy(commemorative = false))))
    val towns = Holidays.townsOf(data, "RJ")
    assertEquals(true, towns.contains("3302403" to "Macaé"))
    assertEquals(27, Holidays.STATES.size)
  }
}
