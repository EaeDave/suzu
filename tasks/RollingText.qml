import QtQuick
import qs.Commons

// A text that rolls when it changes: only the characters that differ move, up
// when its number grew and down when it fell. Kept as one plain Text at rest.
Item {
  id: root

  property string text: ""
  property alias font: label.font
  property alias color: label.color
  // Off, a change just shows: another day's count is not a count that grew.
  property bool rolls: true
  // The whole text rolls as one piece (a month's name), and which way: 1 up, -1
  // down, 0 by its number.
  property bool whole: false
  property int direction: 0

  property string last: ""
  property string before: ""
  property int way: 1
  property real turned: 1
  readonly property bool rolling: turned < 1

  implicitWidth: label.implicitWidth
  implicitHeight: label.implicitHeight
  baselineOffset: label.baselineOffset

  // What a count starts with, "1,5/2" too.
  function count(text) { return parseFloat(text.replace(",", ".")) }

  // Counted from the right, where a number keeps its place as it grows.
  function piece(text, index) {
    return root.whole ? text : text.charAt(text.length - 1 - index)
  }

  onTextChanged: {
    if (root.rolls && root.last !== "" && Style.duration(1) > 0) {
      root.before = root.last
      root.way = root.direction || (root.count(root.text) < root.count(root.last) ? -1 : 1)
      roll.restart()
    } else roll.complete()
    root.last = root.text
  }

  NumberAnimation {
    id: roll
    target: root
    property: "turned"
    from: 0
    to: 1
    duration: Style.duration(240)
    easing.type: Easing.BezierSpline
    easing.bezierCurve: Style.easeOut
  }

  Text {
    id: label
    visible: !root.rolling
    textFormat: Text.PlainText
    text: root.text
  }

  Row {
    visible: root.rolling
    // Two months' names share their middle; a number keeps its right end.
    x: (root.width - width) / (root.whole ? 2 : 1)
    layoutDirection: Qt.RightToLeft

    Repeater {
      model: !root.rolling ? 0 : root.whole ? 1 : Math.max(root.text.length, root.before.length)

      Item {
        id: cell
        required property int index
        readonly property string now: root.piece(root.text, index)
        readonly property string then: root.piece(root.before, index)
        width: Math.max(coming.implicitWidth, leaving.implicitWidth)
        height: root.height
        clip: true

        Text {
          id: coming
          x: (cell.width - width) / (root.whole ? 2 : 1)
          y: cell.now === cell.then ? 0 : root.way * (1 - root.turned) * cell.height
          textFormat: Text.PlainText
          text: cell.now
          color: root.color
          font: root.font
        }
        Text {
          id: leaving
          visible: cell.now !== cell.then
          x: (cell.width - width) / (root.whole ? 2 : 1)
          y: -root.way * root.turned * cell.height
          opacity: 1 - root.turned
          textFormat: Text.PlainText
          text: cell.then
          color: root.color
          font: root.font
        }
      }
    }
  }
}
