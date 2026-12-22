import QtQuick
import Quickshell
import Quickshell.Wayland
import qs.Commons
import qs.Commons as Commons
import "../brand"
import "../i18n"

// For a starred task when nobody is at the computer: the screen goes dark and
// only the bell is left, with the task under it, until someone answers. Esc and
// its two words answer; every other key does nothing, so none completes a task
// by accident.
PanelWindow {
  id: root

  required property real middle
  required property int barSize
  // The starred tasks that wait, oldest first, each with its list's name.
  property var tasks: []
  // On the screen in use: the one that gets the keyboard.
  property bool primary: false
  property string fontFamily: Style.font.family
  property bool closing: false
  // The one it shows, kept while it closes.
  property var task: null
  readonly property real center: Math.max(Style.space(260), Math.min(root.width - Style.space(260), root.middle))
  // Where the bell hangs, so that with the words under it, it is in the middle.
  readonly property real hung: Math.max(Style.space(60), (root.height - Style.space(560)) / 2)

  signal rang()
  signal seen()
  signal completed(string id)
  signal gone()

  onTasksChanged: if (tasks.length > 0) task = tasks[tasks.length - 1]
  Component.onCompleted: {
    if (tasks.length > 0) task = tasks[tasks.length - 1]
    veil.opacity = 0.93
    letDown.start()
  }

  // A strike rings it once it is down, or right then if it already is.
  property bool struck: false
  property bool down: false
  function ring() {
    struck = true
    if (down) strike.restart()
  }

  function answer(done) {
    if (closing) return
    if (done && task) completed(task.id)
    else seen()
  }

  function close() {
    if (closing) return
    closing = true
    letDown.stop()
    strike.stop()
    veil.opacity = 0
    goUp.start()
  }

  anchors { top: true; bottom: true; left: true; right: true }
  margins.top: root.barSize
  exclusionMode: ExclusionMode.Ignore
  color: "transparent"
  WlrLayershell.layer: WlrLayer.Overlay
  WlrLayershell.keyboardFocus: root.primary && !root.closing ? WlrKeyboardFocus.Exclusive : WlrKeyboardFocus.None
  WlrLayershell.namespace: "suzu-curtain"

  Rectangle {
    id: veil
    anchors.fill: parent
    color: Commons.Color.background
    opacity: 0
    focus: true
    Behavior on opacity { NumberAnimation { duration: Style.duration(600); easing.type: Easing.InOutSine } }
    Keys.onPressed: event => {
      event.accepted = true
      if (event.key === Qt.Key_Escape) root.answer(false)
    }

    // Nothing behind it gets a click.
    MouseArea { anchors.fill: parent }
  }

  SequentialAnimation {
    id: letDown
    PauseAnimation { duration: Style.duration(400) }
    ParallelAnimation {
      NumberAnimation { target: bell; property: "y"; to: root.hung; duration: Style.duration(1500); easing.type: Easing.OutSine }
      SequentialAnimation {
        PauseAnimation { duration: Style.duration(1000) }
        ScriptAction { script: { root.down = true; if (root.struck) strike.restart() } }
      }
    }
    // With the animations off it is down before the window has its size.
    onFinished: bell.y = Qt.binding(function() { return root.hung })
  }

  // As HangingBell's: the sound is asked for a little before the first hit.
  SequentialAnimation {
    id: strike
    ScriptAction { script: bell.ring(25) }
    PauseAnimation { duration: Style.duration(500 / bell.speed - 30) }
    ScriptAction { script: root.rang() }
  }

  SequentialAnimation {
    id: goUp
    NumberAnimation { target: bell; property: "y"; to: -bell.size - Style.space(14); duration: Style.duration(700); easing.type: Easing.InSine }
    onFinished: root.gone()
  }

  Rectangle {
    readonly property real across: bell.give
    readonly property real below: bell.y + 0.04 * bell.size
    visible: below > 0
    x: Math.round(root.center)
    width: Style.spacing.hairline
    height: Math.sqrt(across * across + below * below)
    transformOrigin: Item.Top
    rotation: -Math.atan2(across, below) * 180 / Math.PI
    antialiasing: true
    color: Qt.alpha(Commons.Color.foreground, 0.55)
  }

  Bell {
    id: bell
    readonly property real give: -0.0022 * size * angle
    x: root.center - size / 2 + give
    y: -size - Style.space(14)
    size: Style.space(220)
    color: Commons.Color.foreground
    reach: 1.2
    // As slow as the big one under the bar, whose sound it has.
    period: 0.479

    MouseArea {
      anchors.fill: parent
      cursorShape: Qt.PointingHandCursor
      onClicked: root.answer(false)
    }
  }

  component Word: Rectangle {
    id: word
    property string text: ""
    property color tint: Commons.Color.foreground
    signal pressed()
    width: Style.space(150)
    height: Style.space(40)
    radius: Style.cornerRadius
    color: wordMouse.containsMouse ? Qt.alpha(tint, 0.14) : "transparent"
    border.width: Style.spacing.hairline
    border.color: Qt.alpha(tint, 0.7)
    Accessible.role: Accessible.Button
    Accessible.name: text
    Accessible.onPressAction: word.pressed()

    Text {
      anchors.centerIn: parent
      text: word.text
      color: word.tint
      font.family: root.fontFamily
      font.pixelSize: Style.font.heading
    }

    MouseArea {
      id: wordMouse
      anchors.fill: parent
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      onClicked: word.pressed()
    }
  }

  Column {
    x: root.center - width / 2
    y: root.hung + Style.space(270)
    width: Style.space(500)
    spacing: Style.space(10)
    opacity: veil.opacity / 0.93

    Text {
      anchors.horizontalCenter: parent.horizontalCenter
      text: root.task ? root.task.time : ""
      color: Commons.Color.foreground
      font.family: root.fontFamily
      font.pixelSize: Style.font.displayLarge * 2
    }

    Text {
      width: parent.width
      horizontalAlignment: Text.AlignHCenter
      textFormat: Text.PlainText
      text: root.task ? root.task.title : ""
      wrapMode: Text.Wrap
      maximumLineCount: 3
      elide: Text.ElideRight
      color: Commons.Color.foreground
      font.family: root.fontFamily
      font.pixelSize: Style.font.display
    }

    // Its line stays when it has nothing to say, or the words would move from under
    // the pointer as one of several is done. A Column skips an item with no width.
    Text {
      width: parent.width
      height: Style.space(20)
      horizontalAlignment: Text.AlignHCenter
      textFormat: Text.PlainText
      text: root.tasks.length > 1 ? Lang.t("bellMore").arg(root.tasks.length - 1) : root.task ? root.task.list || "" : ""
      color: Qt.darker(Commons.Color.foreground, 1.6)
      font.family: root.fontFamily
      font.pixelSize: Style.font.title
    }

    Item { width: 1; height: Style.space(10) }

    Row {
      anchors.horizontalCenter: parent.horizontalCenter
      spacing: Style.space(16)

      Word {
        text: Lang.t("bellDone")
        tint: Commons.Color.accent
        onPressed: root.answer(true)
      }

      Word {
        text: Lang.t("bellClose")
        tint: Qt.darker(Commons.Color.foreground, 1.4)
        onPressed: root.answer(false)
      }
    }
  }
}
