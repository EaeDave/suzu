import QtQuick
import qs.Commons
import qs.Commons as Commons
import "Icons.js" as Icons

// The grid under the field's icon slot: the icons in rows of 8 and, in the
// corner, ✕ for none. No text: the icons say it.
Rectangle {
  id: root

  // The key of the icon now chosen, "" for none.
  property string selected: ""
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family

  signal picked(string key)

  readonly property real cell: Style.space(30)

  width: cell * Icons.COLUMNS + Style.space(8)
  height: header.height + grid.height + Style.space(8)
  radius: Style.cornerRadius
  color: Commons.Color.popups.background
  border.width: Style.spacing.hairline
  border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

  Item {
    id: header
    x: Style.space(4)
    y: Style.space(4)
    width: parent.width - Style.space(8)
    height: Style.space(22)

    Text {
      objectName: "iconClear"
      anchors.right: parent.right
      anchors.rightMargin: Style.space(8)
      anchors.verticalCenter: parent.verticalCenter
      text: "\u{F0156}"
      color: clearMouse.containsMouse ? root.foreground : Qt.darker(root.foreground, 1.5)
      font.family: root.fontFamily
      font.pixelSize: Style.font.body

      MouseArea {
        id: clearMouse
        anchors.fill: parent
        anchors.margins: -Style.space(4)
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: root.picked("")
      }
    }
  }

  Grid {
    id: grid
    x: Style.space(4)
    y: header.y + header.height
    columns: Icons.COLUMNS

    Repeater {
      model: Icons.ICONS

      Rectangle {
        id: cellItem
        required property var modelData
        readonly property bool chosen: root.selected === modelData.key
        objectName: "icon-" + modelData.key
        width: root.cell
        height: root.cell
        radius: Style.cornerRadius
        color: chosen ? Qt.rgba(Commons.Color.accent.r, Commons.Color.accent.g, Commons.Color.accent.b, 0.14)
          : cellMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
        border.width: chosen ? Style.spacing.hairline : 0
        border.color: Commons.Color.accent

        Text {
          anchors.centerIn: parent
          text: cellItem.modelData.glyph
          color: root.foreground
          font.family: root.fontFamily
          font.pixelSize: Style.font.iconLarge
        }

        MouseArea {
          id: cellMouse
          anchors.fill: parent
          hoverEnabled: true
          cursorShape: Qt.PointingHandCursor
          onClicked: root.picked(cellItem.modelData.key)
        }
      }
    }
  }
}
