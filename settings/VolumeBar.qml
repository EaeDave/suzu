import QtQuick
import qs.Commons
import qs.Commons as Commons

// A volume as rising bars: click or drag to set it, and on release it says
// so (for a sample at the new level). Off dims it and takes no input.
Item {
  id: root

  // 0 to 100.
  property int value: 100
  property bool active: true
  property bool hasCursor: false
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  readonly property int segments: 12
  readonly property int lit: Math.round(value / 100 * segments)

  signal moved(int value)
  signal released(int value)

  // The value of the segment under x: the first one is the quietest, never 0
  // (the switch is how to silence it).
  function valueAt(x) {
    var index = Math.max(0, Math.min(segments - 1, Math.floor(x / (bars.width / segments))))
    return Math.round((index + 1) / segments * 100)
  }

  // A press or drag at x: says so only when the segment changes, so a drag
  // does not save the same value at every pointer move.
  function drag(x) {
    var next = root.valueAt(x)
    if (next !== root.value) root.moved(next)
  }

  // One segment up or down, from the keyboard.
  function step(direction) {
    var next = Math.max(1, Math.min(segments, lit + direction))
    return Math.round(next / segments * 100)
  }

  implicitWidth: bars.width + Style.space(8) + percent.width
  implicitHeight: Style.space(24)

  Rectangle {
    anchors.fill: bars
    anchors.margins: -Style.space(4)
    visible: root.hasCursor
    radius: Style.cornerRadius
    color: "transparent"
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)
  }

  Row {
    id: bars
    objectName: "volumeBars"
    anchors.verticalCenter: parent.verticalCenter
    spacing: Style.space(3)

    Repeater {
      model: root.segments

      Rectangle {
        required property int index
        anchors.bottom: parent.bottom
        width: Style.space(5)
        height: Style.space(4) + index * Style.space(1.4)
        radius: Math.min(Style.cornerRadius, 1)
        color: index < root.lit
          ? (root.active ? Commons.Color.accent : Qt.darker(root.foreground, 2.2))
          : Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, root.active ? 0.15 : 0.07)
        Behavior on color { ColorAnimation { duration: Style.duration(120) } }
      }
    }
  }

  Text {
    id: percent
    anchors.left: bars.right
    anchors.leftMargin: Style.space(8)
    anchors.verticalCenter: parent.verticalCenter
    textFormat: Text.PlainText
    text: root.value + "%"
    color: Qt.darker(root.foreground, root.active ? 1.5 : 2.2)
    font.family: root.fontFamily
    font.pixelSize: Style.font.caption
  }

  MouseArea {
    anchors.fill: bars
    anchors.margins: -Style.space(4)
    enabled: root.active
    cursorShape: Qt.PointingHandCursor
    onPressed: function(mouse) { root.drag(mouse.x - Style.space(4)) }
    onPositionChanged: function(mouse) { if (pressed) root.drag(mouse.x - Style.space(4)) }
    onReleased: function(mouse) { root.released(root.valueAt(mouse.x - Style.space(4))) }
  }
}
