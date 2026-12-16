import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui

// When a late task was done: on its due day (picked by default) or today.
// Omarchy's ConfirmDialog in look and keys, with a third button: Left/Right
// or Tab move, Enter picks, Esc or a click outside cancels.
Item {
  id: root

  property bool opened: false
  property string message: ""
  property string dueText: ""
  property string todayText: ""
  property string cancelText: ""
  // 0 due day, 1 today, 2 cancel.
  property int selectedIndex: 0
  property color scrim: Util.alpha(Commons.Color.background, 0.7)
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family

  signal pickedDue()
  signal pickedToday()
  signal canceled()

  function activate(index) {
    if (index === 0) root.pickedDue()
    else if (index === 1) root.pickedToday()
    else root.canceled()
  }

  function handleKey(event) {
    if (!root.opened) return false
    if (event.key === Qt.Key_Escape) {
      root.canceled()
    } else if (event.key === Qt.Key_Right || event.text === "l" || event.key === Qt.Key_Tab) {
      root.selectedIndex = (root.selectedIndex + 1) % 3
    } else if (event.key === Qt.Key_Left || event.text === "h" || event.key === Qt.Key_Backtab) {
      root.selectedIndex = (root.selectedIndex + 2) % 3
    } else if (event.key === Qt.Key_Return || event.key === Qt.Key_Enter) {
      root.activate(root.selectedIndex)
    } else {
      return false
    }
    return true
  }

  visible: opened

  Rectangle {
    anchors.fill: parent
    color: root.scrim

    MouseArea { anchors.fill: parent; onClicked: root.canceled() }

    BorderSurface {
      id: card
      width: Math.min(parent.width - Style.space(32), Style.space(400))
      height: card.contentTopInset + card.contentBottomInset + messageText.implicitHeight + Style.space(20) + Style.space(34)
      anchors.centerIn: parent
      color: Commons.Color.background
      borderSpec: Border.flat(Commons.Color.accent, Style.normalBorderWidth)
      padding: Style.space(18)
      radius: Style.cornerRadius

      MouseArea { anchors.fill: parent; onClicked: {} }

      Item {
        anchors.fill: parent
        anchors.topMargin: card.contentTopInset
        anchors.rightMargin: card.contentRightInset
        anchors.bottomMargin: card.contentBottomInset
        anchors.leftMargin: card.contentLeftInset

        Text {
          id: messageText
          textFormat: Text.PlainText
          anchors.left: parent.left
          anchors.right: parent.right
          anchors.top: parent.top
          text: root.message
          color: root.foreground
          font.family: root.fontFamily
          font.pixelSize: Style.font.title
          wrapMode: Text.WordWrap
        }

        Row {
          anchors.right: parent.right
          anchors.bottom: parent.bottom
          spacing: Style.space(10)

          Repeater {
            model: [root.dueText, root.todayText, root.cancelText]

            BorderSurface {
              id: button
              required property int index
              required property string modelData
              readonly property bool selected: root.selectedIndex === index

              objectName: "doneDateButton" + index
              width: Style.space(index === 0 ? 108 : 88)
              height: Style.space(34)
              color: selected ? Util.alpha(root.foreground, 0.08) : "transparent"
              borderSpec: Border.flat(selected ? Commons.Color.accent : Util.alpha(root.foreground, 0.38), Style.normalBorderWidth)
              radius: 0

              Text {
                textFormat: Text.PlainText
                anchors.centerIn: parent
                text: button.modelData
                color: button.selected ? Commons.Color.accent : root.foreground
                font.family: root.fontFamily
                font.pixelSize: Style.font.caption
              }

              MouseArea {
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onEntered: root.selectedIndex = button.index
                onClicked: root.activate(button.index)
              }
            }
          }
        }
      }
    }
  }
}
