.pragma library

// Suzu's mark in its parts, in a 100x100 box (assets/suzu-mark.svg, the same
// numbers): SuzuMark draws them still, Bell hangs them by the ring. Under
// 20 px (the bar) the days would only blur: the bell is plain and its ring and
// clapper a little larger.

var BODY = "M50 11.49C31.42 11.49 22.62 25.18 21.64 42.79C20.66 61.37 16.75 70.17 7.95 80.93L57.82 80.93L81.07 61.14C79.61 56.09 78.75 50.22 78.36 42.79C77.38 25.18 68.58 11.49 50 11.49Z"
var CORNER = "M57.82 80.93L92.05 80.93C85.21 72.13 81.78 65.77 81.07 61.14Z"
// The body and the corner as one, for the bell's echoes.
var OUTLINE = "M50 11.49C31.42 11.49 22.62 25.18 21.64 42.79C20.66 61.37 16.75 70.17 7.95 80.93L92.05 80.93C83.25 70.17 79.34 61.37 78.36 42.79C77.38 25.18 68.58 11.49 50 11.49Z"
// How far down the box it hangs from: the middle of its ring.
var HOOK = 7.09

// The center of a circle, its radius, and 0 for a solid or 1 for a hole: the
// holes run against the outline, so winding leaves them open.
function circle(x, y, r, hole) {
  var arc = "A" + r + " " + r + " 0 1 " + hole + " "
  return "M" + (x - r) + " " + y + arc + (x + r) + " " + y + arc + (x - r) + " " + y + "Z"
}

function plain(size) {
  return size < 20
}

// The ring and the body, the month's nine days cut out of it.
function hanging(size) {
  var small = plain(size)
  var path = circle(50, small ? 8.07 : 7.09, small ? 8.07 : 7.09, 0) + circle(50, small ? 8.07 : 7.09, small ? 2.54 : 2.69, 1) + BODY
  if (small) return path
  var columns = [37.285, 50, 62.715]
  var rows = [27.14, 39.36, 51.59]
  for (var r = 0; r < 3; r++)
    for (var c = 0; c < 3; c++) path += circle(columns[c], rows[r], 4.11, 1)
  return path
}

function clapper(size) {
  return circle(50, 92.67, plain(size) ? 8.02 : 7.33, 0)
}
