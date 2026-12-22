import QtQuick
import qs.Commons
import qs.Commons as Commons
import "../brand"

// The bar's bell out on its thread, in the room under the bar. Rung, it comes
// from behind the bar, rings and goes back up; while something waits to be seen
// it stays instead, down for a while and then drawn up till only its rim peeks
// out. The pointer brings it down again, with a tag on the clapper that says what
// rang; a click is "seen": a tug, and up it goes. A starred task's bell is bigger
// and stays down, tag and all, till then.
Item {
  id: root

  // The tasks and habits that wait to be seen, oldest first.
  property var tasks: []
  property bool big: false
  // As big as asked, but not while the tag still shows what was just done, nor
  // on its way out: a big one leaves big.
  property bool large: big
  function fit() { if (!tag.lingering && (big || tasks.length > 0)) large = big }
  property string fontFamily: Style.font.family
  // Where the screen ends on each side, for the tag of a clock beside its edge.
  property real leftEdge: 0
  property real rightEdge: width
  // Set once it is on screen: moving before that, it would show up halfway.
  property bool ready: false

  // Time for the sound, so it is heard as the clapper first hits.
  signal rang()
  signal hit(real force)
  signal seen()
  signal answered(var item)
  // Back behind the bar, with nothing more to tell.
  signal gone()

  // Its rim is below the bar: the bar's little bell is away meanwhile.
  readonly property bool out: bell.y > -0.8 * bell.size
  // The bell's middle, where its waves start.
  readonly property real middle: bell.y + 0.48 * bell.size
  // What takes the pointer; the rest of the room lets it through.
  readonly property Item reach: reachArea
  readonly property bool telling: (tasks.length > 0 || tag.lingering) && !leaving && !ringing && (large || pointed)

  // ---- How far under the bar its top is, in each state.
  readonly property real full: Style.space(large ? 140 : 76)
  readonly property real up: -full - Style.space(14)
  readonly property real peeking: Style.space(34) - full
  readonly property real near: Style.space(10)
  readonly property real down: Style.space(72)
  readonly property real at: bell.y

  property bool ringing: false
  // Down for a while after it rang.
  property bool held: false
  property bool leaving: false
  property bool pointed: false

  function place() {
    if (leaving || (tasks.length === 0 && !held && !tag.lingering)) return up
    if (large || held) return down
    return pointed ? near : peeking
  }

  function settle() {
    if (!ready || ringing || tug.running) return
    var to = place()
    if (move.running ? move.to === to : bell.y === to) return
    move.stop()
    move.to = to
    // Up it goes as slowly as it came down, however far it hung.
    move.duration = Style.duration(to === near ? 260 : to === up ? Math.max(300, 1100 * (bell.y - up) / (down - up)) : 700)
    move.easing.type = to === up ? Easing.InSine : Easing.InOutSine
    move.start()
  }

  function arrived() {
    if (bell.y !== up) return
    leaving = false
    if (place() === up) gone()
    else settle()
  }

  function ring() {
    move.stop()
    tug.stop()
    stay.stop()
    // First of all: what follows would move it.
    ringing = true
    leaving = false
    held = true
    if (ready) letDown.restart()
  }

  // The click: seen, whatever it was telling.
  function pull() {
    if (leaving || ringing || tasks.length === 0) return
    move.stop()
    leaving = true
    held = false
    dip.to = bell.y + Style.space(12)
    tug.restart()
  }

  onReadyChanged: {
    if (!ready) return
    if (ringing) letDown.restart()
    // Seen before it ever showed.
    else if (place() === up) gone()
    else settle()
  }
  onTasksChanged: {
    fit()
    settle()
  }
  onBigChanged: {
    fit()
    settle()
  }
  // Only its moves place it from here on: bound, it would jump as its size changes.
  Component.onCompleted: {
    large = big
    bell.y = up
  }
  onHeldChanged: settle()
  onPointedChanged: settle()

  NumberAnimation {
    id: move
    target: bell
    property: "y"
    onFinished: root.arrived()
  }

  SequentialAnimation {
    id: letDown

    // Hyprland fades a new window in; the bell waits behind the bar till then.
    PauseAnimation { duration: Style.duration(140) }
    ParallelAnimation {
      NumberAnimation { target: bell; property: "y"; to: root.down; duration: Style.duration(1250); easing.type: Easing.OutSine }
      SequentialAnimation {
        PauseAnimation { duration: Style.duration(800) }
        ScriptAction { script: bell.ring(25) }
        // The first hit is half a radian of its swing after the push, and a
        // sound takes 30 ms to be heard.
        PauseAnimation { duration: Style.duration(500 / bell.speed - 30) }
        ScriptAction { script: root.rang() }
      }
    }
    onFinished: {
      root.ringing = false
      stay.restart()
      root.settle()
    }
  }

  // With nothing waiting, till its last echo is gone and it hardly swings.
  Timer {
    id: stay
    interval: root.tasks.length > 0 ? 8000 : 2050
    onTriggered: if (!root.pointed) root.held = false
  }

  SequentialAnimation {
    id: tug
    NumberAnimation { id: dip; target: bell; property: "y"; duration: Style.duration(130); easing.type: Easing.OutQuad }
    ScriptAction { script: { bell.ring(6); root.seen() } }
    onFinished: root.settle()
  }

  // From the bar straight to the bell's ring, wherever that is.
  Rectangle {
    readonly property real across: bell.give
    readonly property real below: bell.y + 0.04 * bell.size
    visible: below > 0
    x: Math.round(root.width / 2)
    width: Style.spacing.hairline
    height: Math.sqrt(across * across + below * below)
    transformOrigin: Item.Top
    rotation: -Math.atan2(across, below) * 180 / Math.PI
    antialiasing: true
    color: Qt.alpha(Commons.Color.foreground, 0.55)
  }

  // And from the clapper to the tag, which hangs still while the bell swings.
  Rectangle {
    readonly property real turn: bell.clapperAngle * Math.PI / 180
    readonly property real across: root.width / 2 - x
    readonly property real below: tag.y - y
    visible: tag.visible && below > 0
    opacity: tag.opacity
    x: bell.x + bell.size / 2 - 0.929 * bell.size * Math.sin(turn)
    y: bell.y + bell.size * (0.071 + 0.929 * Math.cos(turn))
    width: Style.spacing.hairline
    height: Math.sqrt(across * across + below * below)
    transformOrigin: Item.Top
    rotation: -Math.atan2(across, below) * 180 / Math.PI
    antialiasing: true
    color: Qt.alpha(Commons.Color.foreground, 0.55)
  }

  Bell {
    id: bell
    // A bell swings about its weight, so its ring gives to the other side.
    readonly property real give: -0.0022 * size * angle * Math.max(0, Math.min(1, y / root.down))
    x: (root.width - size) / 2 + give
    y: root.up
    size: root.full
    Behavior on size { NumberAnimation { duration: Style.duration(300); easing.type: Easing.InOutSine } }
    // The theme's, not the bar's: out here it hangs over any wallpaper.
    color: Commons.Color.foreground
    halo: Commons.Color.background
    reach: 1.5
    period: 0.6
    onHit: force => root.hit(force)

    MouseArea {
      anchors.fill: parent
      enabled: reachArea.on
      cursorShape: Qt.PointingHandCursor
      onClicked: root.pull()
    }
  }

  BellTag {
    id: tag
    objectName: "bellTag"
    x: Math.round(Math.max(root.leftEdge + Style.space(8), Math.min(root.rightEdge - width - Style.space(8), (root.width - width) / 2)))
    y: Math.round(bell.y + bell.size + Style.space(16))
    tasks: root.tasks
    big: root.large
    fontFamily: root.fontFamily
    visible: opacity > 0
    opacity: root.telling ? 1 : 0
    Behavior on opacity { NumberAnimation { duration: Style.duration(160) } }
    onLingeringChanged: {
      root.fit()
      root.settle()
    }
    onAnswered: item => root.answered(item)
    onDismissed: root.pull()
  }

  Item {
    id: reachArea
    readonly property bool on: root.tasks.length > 0 && !root.ringing && !root.leaving
    readonly property real side: (root.width - bell.size) / 2
    x: root.telling ? Math.min(tag.x, side) : side
    width: !on ? 0 : (root.telling ? Math.max(tag.x + tag.width, side + bell.size) : side + bell.size) - x
    height: !on ? 0 : Math.max(0, root.telling ? tag.y + tag.height : bell.y + bell.size)

    HoverHandler {
      onHoveredChanged: {
        if (hovered) {
          away.stop()
          root.pointed = true
        } else away.restart()
      }
    }
  }

  // A pointer that only slips off for a moment does not send it up.
  Timer {
    id: away
    interval: 350
    onTriggered: {
      root.pointed = false
      if (!stay.running) root.held = false
    }
  }
}
