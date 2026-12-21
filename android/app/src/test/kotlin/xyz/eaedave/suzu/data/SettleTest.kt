package xyz.eaedave.suzu.data

import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

// After a write the sync and the reminder check wait for writes to settle:
// a burst of taps is one run, a second after the last one, never one per tap.
@RunWith(RobolectricTestRunner::class)
class SettleTest {
  private val looper = shadowOf(Looper.getMainLooper())

  @Test
  fun aBurstRunsOnceAfterTheLastPoke() {
    var runs = 0
    val settle = Settle(Looper.getMainLooper(), 1000) { runs++ }

    settle.poke()
    looper.idleFor(Duration.ofMillis(600))
    settle.poke()
    looper.idleFor(Duration.ofMillis(600))
    settle.poke()
    looper.idleFor(Duration.ofMillis(999))
    assertEquals(0, runs)

    looper.idleFor(Duration.ofMillis(1))
    assertEquals(1, runs)
    looper.idleFor(Duration.ofSeconds(5))
    assertEquals(1, runs)
  }

  @Test
  fun aPokeAfterTheRunRunsAgain() {
    var runs = 0
    val settle = Settle(Looper.getMainLooper(), 1000) { runs++ }

    settle.poke()
    looper.idleFor(Duration.ofSeconds(1))
    settle.poke()
    looper.idleFor(Duration.ofSeconds(1))
    assertEquals(2, runs)
  }
}
