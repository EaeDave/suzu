import QtQuick
import Quickshell
import Quickshell.Wayland
import qs.Commons
import qs.Commons as Commons
import "../brand"

// The bar's bell let down on a thread: it comes from behind the bar, rings and
// goes back up once quiet, in under five seconds. A window of its own just under
// the bar, there only for that; clicks go through it and a fullscreen window
// covers it.
PanelWindow {
  id: root

  // The middle of the bar's bell on the screen, and how thick the bar is.
  required property real middle
  required property int barSize

  // Its rim is below the bar: the bar's little bell is away meanwhile.
  readonly property bool out: bell.y > -0.8 * bell.size
  // How far under the bar it comes to hang.
  readonly property real depth: Style.space(72)
  // Time for the chime, so it is heard as the clapper first hits.
  signal rang()
  signal done()

  // Drawing a new window takes a while, and by the clock the bell would show up
  // halfway down: all of it waits for the first frame.
  property bool drawn: false
  Connections {
    target: root.drawn ? null : bell.Window.window
    function onFrameSwapped() { root.drawn = true }
  }

  anchors { top: true; left: true }
  margins { top: root.barSize; left: Math.round(root.middle - root.implicitWidth / 2) }
  implicitWidth: Style.space(220)
  implicitHeight: Style.space(190)
  exclusionMode: ExclusionMode.Ignore
  color: "transparent"
  mask: Region {}
  WlrLayershell.layer: WlrLayer.Top
  WlrLayershell.keyboardFocus: WlrKeyboardFocus.None
  WlrLayershell.namespace: "suzu-bell"

  // Under a lock screen no frame is drawn, and the bell would still be on its
  // way down hours later.
  Timer {
    running: true
    interval: 8000
    onTriggered: root.done()
  }

  SequentialAnimation {
    running: root.drawn

    // Hyprland fades a new window in; the bell waits behind the bar till then.
    PauseAnimation { duration: Style.duration(140) }
    ParallelAnimation {
      NumberAnimation { target: bell; property: "y"; from: -bell.size - Style.space(6); to: root.depth; duration: Style.duration(1250); easing.type: Easing.OutSine }
      SequentialAnimation {
        PauseAnimation { duration: Style.duration(800) }
        ScriptAction { script: bell.ring(25) }
        // The first hit is 70 ms from the push, and a sound takes 30 to be heard.
        PauseAnimation { duration: Style.duration(40) }
        ScriptAction { script: root.rang() }
      }
    }
    // Till its last echo is gone and it hardly swings.
    PauseAnimation { duration: Style.duration(2050) }
    NumberAnimation { target: bell; property: "y"; to: -bell.size - Style.space(14); duration: Style.duration(1100); easing.type: Easing.InSine }
    ScriptAction { script: root.done() }
  }

  // Straight from the bar to the bell's ring, wherever that is.
  Rectangle {
    readonly property real across: bell.give
    readonly property real down: bell.y + 0.04 * bell.size
    visible: down > 0
    x: Math.round(root.width / 2)
    width: Style.spacing.hairline
    height: Math.sqrt(across * across + down * down)
    transformOrigin: Item.Top
    rotation: -Math.atan2(across, down) * 180 / Math.PI
    antialiasing: true
    color: Qt.alpha(Commons.Color.foreground, 0.55)
  }

  Bell {
    id: bell
    // A bell swings about its weight, so its ring gives to the other side.
    readonly property real give: -0.0022 * size * angle * Math.max(0, Math.min(1, y / root.depth))
    x: (root.width - size) / 2 + give
    y: -size - Style.space(6)
    size: Style.space(76)
    // The theme's, not the bar's: out here it hangs over any wallpaper.
    color: Commons.Color.foreground
    halo: Commons.Color.background
    reach: 1.5
    period: 0.6
  }
}
