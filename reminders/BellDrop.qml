import QtQuick
import Quickshell
import Quickshell.Wayland
import qs.Commons

// The window under the bar the bell hangs in (HangingBell), there only while it
// is out. Clicks go through all of it but the bell and its tag, and a fullscreen
// window covers it.
PanelWindow {
  id: root

  // The middle of the bar's bell on the screen, and how thick the bar is.
  required property real middle
  required property int barSize
  readonly property alias bell: hanging

  // Drawing a new window takes a while: all of it waits for the first frame,
  // but not forever, as a screen that is off may draw none.
  property bool drawn: false
  Connections {
    target: root.drawn ? null : hanging.Window.window
    function onFrameSwapped() { root.drawn = true }
  }
  Timer {
    running: !root.drawn
    interval: 1000
    onTriggered: root.drawn = true
  }

  anchors { top: true; left: true }
  margins { top: root.barSize; left: Math.round(root.middle - root.implicitWidth / 2) }
  // Its tag at its widest (BellTag).
  implicitWidth: Style.space(580)
  implicitHeight: Style.space(440)
  exclusionMode: ExclusionMode.Ignore
  color: "transparent"
  mask: Region { item: hanging.reach }
  WlrLayershell.layer: WlrLayer.Top
  WlrLayershell.keyboardFocus: WlrKeyboardFocus.None
  WlrLayershell.namespace: "suzu-bell"

  HangingBell {
    id: hanging
    anchors.fill: parent
    ready: root.drawn
    leftEdge: -root.margins.left
    rightEdge: root.screen.width - root.margins.left
  }
}
