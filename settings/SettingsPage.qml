import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "../sounds"

// Suzu's settings, icons only: the speaker is the task sounds, the bell the
// reminders. Each has a switch and a volume; releasing a volume plays a sample
// at it. ‹ or Esc goes back. The panel owns the values and saves them.
FocusScope {
  id: root

  property bool soundOn: true
  property int soundVolume: 100
  property bool remindersOn: true
  property int reminderVolume: 100
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  // Tests swap the player for one that plays nothing.
  property alias samplePlayer: sample.player

  // Which control the keyboard is on: sound switch, sound volume, reminder
  // switch, reminder volume.
  property int cursor: 0

  signal changed(string key, var value)
  signal backRequested()
  signal samplePlayed(string name)

  readonly property color dimmed: Qt.darker(foreground, 1.5)

  Sfx {
    id: sample
    onPlayed: name => root.samplePlayed(name)
  }

  function setSound(on) { root.changed("sound.on", on) }
  function setReminders(on) { root.changed("reminders.on", on) }

  function setVolume(key, value, sampleName) {
    root.changed(key, value)
    sample.volume = value / 100
    sample.play(sampleName)
  }

  function handleKey(event) {
    if (event.key === Qt.Key_Escape) {
      root.backRequested()
    } else if (event.key === Qt.Key_Tab || event.key === Qt.Key_Down) {
      root.cursor = (root.cursor + 1) % 4
    } else if (event.key === Qt.Key_Backtab || event.key === Qt.Key_Up) {
      root.cursor = (root.cursor + 3) % 4
    } else if (event.key === Qt.Key_Space || event.key === Qt.Key_Return || event.key === Qt.Key_Enter) {
      if (root.cursor === 0) root.setSound(!root.soundOn)
      else if (root.cursor === 2) root.setReminders(!root.remindersOn)
    } else if (event.key === Qt.Key_Left || event.key === Qt.Key_Right) {
      var direction = event.key === Qt.Key_Right ? 1 : -1
      if (root.cursor === 1 && root.soundOn) root.setVolume("sound.volume", soundBar.step(direction), "complete")
      else if (root.cursor === 3 && root.remindersOn) root.setVolume("reminders.volume", reminderBar.step(direction), "reminder")
    } else {
      return
    }
    event.accepted = true
  }

  Keys.onPressed: function(event) { root.handleKey(event) }

  component Glyph: Text {
    textFormat: Text.PlainText
    color: root.foreground
    font.family: root.fontFamily
    font.pixelSize: Style.font.body
  }

  // ‹ and the gear the page opened from, one button back.
  Item {
    id: header
    objectName: "settingsBack"
    x: Style.space(12)
    y: Style.space(10)
    width: headerRow.width
    height: headerRow.height

    MouseArea {
      id: backMouse
      anchors.fill: parent
      anchors.margins: -Style.space(6)
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      onClicked: root.backRequested()
    }

    Row {
      id: headerRow
      spacing: Style.space(10)

      Glyph {
        text: "\u{F0141}"
        color: backMouse.containsMouse ? root.foreground : root.dimmed
      }

      Glyph {
        objectName: "settingsIcon"
        text: "\u{F0493}"
      }
    }
  }

  Column {
    anchors.top: header.bottom
    anchors.topMargin: Style.space(28)
    anchors.horizontalCenter: parent.horizontalCenter
    width: Math.min(parent.width - Style.space(48), Style.space(420))
    spacing: Style.space(18)

    // Task sounds.
    Item {
      width: parent.width
      height: soundSwitch.height

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: root.soundOn ? "\u{F057E}" : "\u{F0581}"
        color: root.soundOn ? root.foreground : root.dimmed
      }

      ToggleSwitch {
        id: soundSwitch
        objectName: "soundSwitch"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        checked: root.soundOn
        hasCursor: root.activeFocus && root.cursor === 0
        foreground: root.foreground
        onToggled: root.setSound(!root.soundOn)
      }
    }

    VolumeBar {
      id: soundBar
      objectName: "soundVolume"
      x: Style.space(28)
      value: root.soundVolume
      active: root.soundOn
      hasCursor: root.activeFocus && root.cursor === 1
      foreground: root.foreground
      fontFamily: root.fontFamily
      onMoved: function(value) { root.changed("sound.volume", value) }
      onReleased: function(value) { root.setVolume("sound.volume", value, "complete") }
    }

    Rectangle {
      width: parent.width
      height: Style.spacing.hairline
      color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)
    }

    // Reminders.
    Item {
      width: parent.width
      height: reminderSwitch.height

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: root.remindersOn ? "\u{F009A}" : "\u{F009B}"
        color: root.remindersOn ? root.foreground : root.dimmed
      }

      ToggleSwitch {
        id: reminderSwitch
        objectName: "reminderSwitch"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        checked: root.remindersOn
        hasCursor: root.activeFocus && root.cursor === 2
        foreground: root.foreground
        onToggled: root.setReminders(!root.remindersOn)
      }
    }

    VolumeBar {
      id: reminderBar
      objectName: "reminderVolume"
      x: Style.space(28)
      value: root.reminderVolume
      active: root.remindersOn
      hasCursor: root.activeFocus && root.cursor === 3
      foreground: root.foreground
      fontFamily: root.fontFamily
      onMoved: function(value) { root.changed("reminders.volume", value) }
      onReleased: function(value) { root.setVolume("reminders.volume", value, "reminder") }
    }
  }
}
