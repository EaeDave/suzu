package xyz.eaedave.suzu.ui

import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's bell moves as the desktop's (brand/Swing.js), so both hit when the sounds strike. */
class SwingTest {
  /** The ms of each hit and how hard, and when it came to rest, frame by frame. */
  private fun ring(period: Double, frame: Double): Pair<List<Pair<Int, Double>>, Int> {
    val swing = Swing(period)
    swing.strike(25.0)
    val hits = mutableListOf<Pair<Int, Double>>()
    var t = 0.0
    while (swing.moving && t < 20) {
      t += frame
      swing.move(frame).forEach { hits += (t * 1000).roundToInt() to it }
    }
    return hits to (t * 1000).toInt()
  }

  // Swing.js worked out by hand of the same push, step by step (1/480 s).
  @Test
  fun hitsWhenTheDesktopsDoes() {
    val (usual, still) = ring(0.8971, 1.0 / 480)
    assertEquals("three hits, each softer", listOf(69, 573, 1052), usual.map { it.first })
    assertTrue("as hard as there: $usual", usual.map { it.second }.zip(listOf(1.01, 0.91, 0.44)).all { (a, b) -> abs(a - b) < 0.01 })
    assertTrue("and rests after 4 s: $still", still in 3990..4050)
    val (big, _) = ring(1.2175, 1.0 / 480)
    assertEquals("a starred one is slower", listOf(94, 777, 1429), big.map { it.first })
  }

  @Test
  fun theScreensRateChangesNothing() {
    for (rate in listOf(60.0, 90.0, 120.0)) {
      val hits = ring(0.8971, 1 / rate).first.map { it.first }
      assertTrue("at $rate Hz: $hits", hits.size == 3 && hits.zip(listOf(69, 573, 1052)).all { (a, b) -> a - b in -2..18 })
    }
  }

  @Test
  fun aLateBellHitsWithTheSoundsNextStrike() {
    // The sound began at 10 s and strikes at 0, 683 and 1335 ms; the bell hits 94 ms after its push.
    assertEquals(10_683 - 94 - 10_300, BellView.untilStrike(true, 10_000, 10_300).toInt())
    assertEquals(11_335 - 94 - 10_600, BellView.untilStrike(true, 10_000, 10_600).toInt())
    assertEquals("the sound is over: right away", 0, BellView.untilStrike(true, 10_000, 11_500).toInt())
  }
}
