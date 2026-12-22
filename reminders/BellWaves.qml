import QtQuick
import QtQuick.Shapes
import Quickshell
import Quickshell.Wayland
import qs.Commons
import qs.Commons as Commons
import "../brand/BellShape.js" as BellShape

// A starred task's bell is felt on the whole screen: each hit sends the bell's
// outline out past the edges, and a line stays lit around the screen until the
// task is seen, for whoever comes back into the room. Every click goes through.
PanelWindow {
  id: root

  required property int barSize
  // Where the waves start: the bell's middle, across the screen and under the bar.
  required property real middle
  required property real from
  property int next: 0

  function send(force) {
    waves.itemAt(root.next).go(force)
    root.next = (root.next + 1) % waves.count
  }

  anchors { top: true; bottom: true; left: true; right: true }
  margins.top: root.barSize
  exclusionMode: ExclusionMode.Ignore
  color: "transparent"
  mask: Region {}
  WlrLayershell.layer: WlrLayer.Top
  WlrLayershell.keyboardFocus: WlrKeyboardFocus.None
  WlrLayershell.namespace: "suzu-waves"

  Repeater {
    id: waves
    model: 3

    Shape {
      id: wave
      property real force: 0
      property real gone: 1
      // From the bell's own size to one that leaves the screen on every side.
      readonly property real last: 1.05 * Math.max(root.middle / 42, (root.width - root.middle) / 42, (root.height - root.from) / 33)
      readonly property real grown: 1.5 + (last - 1.5) * (1 - Math.pow(1 - gone, 1.7))

      function go(hit) {
        force = Math.min(1, hit)
        travel.restart()
      }

      x: root.middle - 50 * grown
      y: root.from - 48 * grown
      visible: gone < 1
      opacity: 0.8 * force * Math.pow(1 - gone, 1.1)
      preferredRendererType: Shape.CurveRenderer

      NumberAnimation { id: travel; target: wave; property: "gone"; from: 0; to: 1; duration: Style.duration(1700) }

      ShapePath {
        strokeColor: Commons.Color.accent
        strokeWidth: 2
        fillColor: "transparent"
        joinStyle: ShapePath.RoundJoin
        scale: Qt.size(wave.grown, wave.grown)
        PathSvg { path: BellShape.OUTLINE }
      }
    }
  }

  Rectangle {
    anchors.fill: parent
    color: "transparent"
    border.width: Math.max(1, Style.space(2))
    border.color: Commons.Color.accent
    opacity: 0
    Component.onCompleted: opacity = 0.9
    Behavior on opacity { NumberAnimation { duration: Style.duration(900); easing.type: Easing.InOutSine } }
  }
}
