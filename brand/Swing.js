.pragma library

// How a hung bell moves: a heavy pendulum with a lighter, quicker one inside,
// the clapper, that can only go so far from the bell's middle. Struck, the bell
// swings and the clapper hits one side, then the other, weaker each time, until
// both rest. Angles are degrees outside this file and radians within.

var RAD = Math.PI / 180
// Seconds a 34 px bell takes to swing there and back. A bigger one is slower,
// by the square root of its size, as a longer pendulum is.
var PERIOD = 0.74
// How far the clapper can be from the bell's middle.
var REACH = 11 * RAD
// A hit softer than this makes no sound.
var SOFTEST = 0.3
// Within this of straight down, friction at the hook holds the bell where it is.
var HELD = 0.3 * RAD
// The step the motion is worked out in, whatever the screen's frame rate, so a
// swing is the same at 60 Hz and at 200.
var STEP = 1 / 480

function still() {
  return { bell: 0, bellSpeed: 0, clapper: 0, clapperSpeed: 0, moving: false, left: 0 }
}

function speed(size, period) {
  return 2 * Math.PI / ((period || PERIOD) * Math.sqrt(size / 34))
}

// Sets the bell swinging, as a push that would take it `degrees` out.
function strike(state, degrees, w) {
  state.bellSpeed += degrees * RAD * w
  state.moving = true
}

// Moves `seconds` on. Returns how hard each hit in that time was, 1 being a
// full one.
function move(state, seconds, w) {
  var hits = []
  state.left += Math.min(seconds, 0.1)
  while (state.moving && state.left >= STEP) {
    state.left -= STEP
    var force = step(state, w)
    if (force > SOFTEST) hits.push(force)
  }
  return hits
}

function step(s, w) {
  var quick = 2 * w
  s.bellSpeed += (-w * w * Math.sin(s.bell) - 0.17 * w * s.bellSpeed) * STEP
  // Dry friction at the hook, so it comes to rest instead of trembling on.
  var drag = w * w * HELD * STEP
  s.bellSpeed -= Math.max(-drag, Math.min(drag, s.bellSpeed))
  s.bell += s.bellSpeed * STEP
  s.clapperSpeed += (-quick * quick * Math.sin(s.clapper) - 0.4 * quick * s.clapperSpeed) * STEP
  s.clapper += s.clapperSpeed * STEP

  var force = 0
  var apart = s.clapper - s.bell
  if (Math.abs(apart) > REACH) {
    var side = apart > 0 ? 1 : -1
    var closing = s.clapperSpeed - s.bellSpeed
    s.clapper = s.bell + side * REACH
    if (closing * side > 0) {
      s.clapperSpeed = s.bellSpeed - 0.1 * closing
      force = Math.abs(closing) / w / (20 * RAD)
    }
  }
  // Anywhere friction can hold it counts as rest, or it would be held there
  // and never end.
  if (Math.abs(s.bell) < 1.2 * HELD && Math.abs(s.bellSpeed / w) < HELD && Math.abs(s.clapper - s.bell) < 2 * HELD) {
    s.bell = s.bellSpeed = s.clapper = s.clapperSpeed = s.left = 0
    s.moving = false
  }
  return force
}
