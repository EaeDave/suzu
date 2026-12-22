import QtQuick
import qs.Commons
import qs.Commons as Commons
import "../i18n"
import "../tasks/Icons.js" as Icons

// The tag on the clapper, as a Japanese wind bell has its strip of paper: what
// rang and nobody saw yet, a task to check off right there and a habit to take a
// step in. A starred task alone has its two answers in words instead.
Rectangle {
  id: root

  property var tasks: []
  property bool big: false
  property int most: 5
  property string fontFamily: Style.font.family
  readonly property bool alone: big && shown.length === 1
  // The first column is as wide as its widest step ("+250").
  readonly property real lead: shown.reduce(function(most, item) { return Math.max(most, item.step ? metrics.averageCharacterWidth * item.step.length + Style.space(10) : 0) }, Style.space(15))
  FontMetrics { id: metrics; font.family: root.fontFamily; font.pixelSize: Style.font.caption }

  // Checked off, or stepped.
  signal answered(var item)
  signal dismissed()

  // One checked off stays a moment with its ✓, as in the panel's list.
  property var shown: []
  property var checked: []
  property bool lingering: false
  onTasksChanged: if (!lingering) shown = tasks
  Component.onCompleted: shown = tasks

  function check(item) {
    if (checked.indexOf(item.id) !== -1) return
    checked = checked.concat([item.id])
    lingering = true
    linger.restart()
    answered(item)
  }

  Timer {
    id: linger
    interval: Style.duration(500)
    onTriggered: {
      root.checked = []
      root.shown = root.tasks
      root.lingering = false
    }
  }

  width: Math.max(Style.space(190), column.implicitWidth + Style.space(24))
  height: column.implicitHeight + Style.space(16)
  color: Commons.Color.background
  radius: Style.cornerRadius
  border.width: Style.spacing.hairline
  border.color: Qt.alpha(Commons.Color.foreground, 0.4)

  // Anywhere but its boxes and words, it is the bell's own click.
  MouseArea {
    anchors.fill: parent
    cursorShape: Qt.PointingHandCursor
    onClicked: root.dismissed()
  }

  component Word: Text {
    id: word
    signal pressed()
    height: Style.space(24)
    verticalAlignment: Text.AlignVCenter
    textFormat: Text.PlainText
    font.family: root.fontFamily
    font.pixelSize: Style.font.body
    font.underline: wordMouse.containsMouse
    Accessible.role: Accessible.Button
    Accessible.name: text
    Accessible.onPressAction: word.pressed()

    MouseArea {
      id: wordMouse
      anchors.fill: parent
      anchors.margins: -Style.space(6)
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      onClicked: word.pressed()
    }
  }

  Column {
    id: column
    x: Style.space(12)
    y: Style.space(8)
    width: root.width - 2 * x

    Repeater {
      model: root.shown.slice(0, root.most)

      Row {
        id: row
        required property var modelData
        readonly property bool ticked: root.checked.indexOf(modelData.id) !== -1
        height: Style.space(26)
        spacing: Style.space(10)

        // A task's box, or a habit's step ("+1").
        Rectangle {
          visible: !root.alone
          anchors.verticalCenter: parent.verticalCenter
          width: root.lead
          height: Style.space(row.modelData.step ? 17 : 15)
          color: "transparent"
          Accessible.role: row.modelData.step ? Accessible.Button : Accessible.CheckBox
          Accessible.name: (row.modelData.step ? row.modelData.step + " " : "") + row.modelData.title
          Accessible.checked: row.ticked
          Accessible.onPressAction: root.check(row.modelData)

          Rectangle {
            width: row.modelData.step ? parent.width : Style.space(15)
            height: parent.height
            radius: Style.space(3)
            color: Qt.alpha(Commons.Color.foreground, row.ticked ? 0.25 : 0)
            border.width: row.ticked ? 0 : row.modelData.step ? Style.spacing.hairline : Style.spaceReal(1.4)
            border.color: Qt.darker(Commons.Color.foreground, 1.6)

            Text {
              anchors.centerIn: parent
              text: row.ticked ? "\u{F012C}" : row.modelData.step || ""
              color: Commons.Color.foreground
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }
          }

          MouseArea {
            anchors.fill: parent
            anchors.margins: -Style.space(5)
            cursorShape: Qt.PointingHandCursor
            onClicked: root.check(row.modelData)
          }
        }

        Text {
          anchors.verticalCenter: parent.verticalCenter
          text: row.modelData.time
          color: Commons.Color.accent
          font.family: root.fontFamily
          font.pixelSize: Style.font.body
        }

        Text {
          visible: text !== ""
          anchors.verticalCenter: parent.verticalCenter
          text: Icons.glyph(row.modelData.icon)
          color: Commons.Color.foreground
          font.family: root.fontFamily
          font.pixelSize: Style.font.iconLarge
        }

        Text {
          anchors.verticalCenter: parent.verticalCenter
          width: Math.min(implicitWidth, Style.space(230))
          textFormat: Text.PlainText
          text: row.modelData.title
          elide: Text.ElideRight
          color: Commons.Color.foreground
          font.family: root.fontFamily
          font.pixelSize: Style.font.body
          font.strikeout: row.ticked && !row.modelData.step
        }

        // How far the habit is, its step taken: "3/12 copos", then "4/12 copos".
        Text {
          objectName: "bellProgress"
          visible: text !== ""
          anchors.verticalCenter: parent.verticalCenter
          width: Math.min(implicitWidth, Style.space(140))
          textFormat: Text.PlainText
          elide: Text.ElideRight
          text: (row.ticked ? row.modelData.stepped : row.modelData.progress) || ""
          color: Qt.darker(Commons.Color.foreground, 1.6)
          font.family: root.fontFamily
          font.pixelSize: Style.font.body
        }
      }
    }

    Text {
      visible: root.shown.length > root.most
      height: Style.space(20)
      verticalAlignment: Text.AlignVCenter
      text: Lang.t("bellMore").arg(root.shown.length - root.most)
      color: Qt.darker(Commons.Color.foreground, 1.6)
      font.family: root.fontFamily
      font.pixelSize: Style.font.caption
    }

    Item {
      visible: root.big
      width: parent.width
      height: Style.space(26)

      Word {
        visible: root.alone
        text: Lang.t("bellDone")
        color: Commons.Color.accent
        onPressed: root.check(root.shown[0])
      }

      Word {
        anchors.right: parent.right
        text: Lang.t("bellClose")
        color: Qt.darker(Commons.Color.foreground, 1.6)
        onPressed: root.dismissed()
      }
    }
  }
}
