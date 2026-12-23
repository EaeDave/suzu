package xyz.eaedave.suzu.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * How a hung bell moves, ported from brand/Swing.js with the same numbers: a
 * heavy pendulum with a lighter, quicker one inside, the clapper, that can only
 * go so far from the bell's middle. Struck, the bell swings and the clapper
 * hits one side, then the other, weaker each time, until both rest. [period] is
 * the seconds of one swing. Angles are degrees outside and radians within.
 */
internal class Swing(period: Double) {
  private companion object {
    const val RAD = PI / 180
    /** How far the clapper can be from the bell's middle. */
    const val REACH = 11 * RAD
    /** A hit softer than this makes no sound. */
    const val SOFTEST = 0.3
    /** Within this of straight down, friction at the hook holds the bell where it is. */
    const val HELD = 0.3 * RAD
    /** The step the motion is worked out in, whatever the screen's frame rate. */
    const val STEP = 1.0 / 480
  }

  private val w = 2 * PI / period
  private var bell = 0.0
  private var bellSpeed = 0.0
  private var clapper = 0.0
  private var clapperSpeed = 0.0
  private var left = 0.0

  var moving = false
    private set
  val angle get() = (bell / RAD).toFloat()
  val clapperAngle get() = (clapper / RAD).toFloat()

  /** Sets the bell swinging, as a push that would take it `degrees` out. */
  fun strike(degrees: Double) {
    bellSpeed += degrees * RAD * w
    moving = true
  }

  /** Moves `seconds` on. Returns how hard each hit in that time was, 1 being a full one. */
  fun move(seconds: Double): List<Double> {
    val hits = mutableListOf<Double>()
    left += min(seconds, 0.1)
    while (moving && left >= STEP) {
      left -= STEP
      val force = step()
      if (force > SOFTEST) hits += force
    }
    return hits
  }

  private fun step(): Double {
    val quick = 2 * w
    bellSpeed += (-w * w * sin(bell) - 0.17 * w * bellSpeed) * STEP
    // Dry friction at the hook, so it comes to rest instead of trembling on.
    val drag = w * w * HELD * STEP
    bellSpeed -= bellSpeed.coerceIn(-drag, drag)
    bell += bellSpeed * STEP
    clapperSpeed += (-quick * quick * sin(clapper) - 0.4 * quick * clapperSpeed) * STEP
    clapper += clapperSpeed * STEP

    var force = 0.0
    val apart = clapper - bell
    if (abs(apart) > REACH) {
      val side = sign(apart)
      val closing = clapperSpeed - bellSpeed
      clapper = bell + side * REACH
      if (closing * side > 0) {
        clapperSpeed = bellSpeed - 0.1 * closing
        force = abs(closing) / w / (20 * RAD)
      }
    }
    // Anywhere friction can hold it counts as rest, or it would be held there and never end.
    if (abs(bell) < 1.2 * HELD && abs(bellSpeed / w) < HELD && abs(clapper - bell) < 2 * HELD) {
      bell = 0.0
      bellSpeed = 0.0
      clapper = 0.0
      clapperSpeed = 0.0
      left = 0.0
      moving = false
    }
    return force
  }
}
