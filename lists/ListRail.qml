import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "ListStore.js" as ListStore

// The lists beside the calendar. Collapsed it is a narrow rail of colored
// dots, a list's name showing on hover; expanded it names the lists with
// their open tasks. A click filters the calendar and the tasks to a list (or
// to all); right click renames, recolors or deletes one, after a
// confirmation. The panel keeps the filter and whether the rail is open.
Item {
  id: root

  property var db: null
  property var colors: null
  // null for every task, or a list id.
  property var filter: null
  property bool expanded: false
  property int revision: 0
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  // Where the delete confirmation spreads; the rail alone is too narrow.
  property Item dialogHost: null
  // The dim behind the delete confirmation, the same as the task one's.
  property color dialogScrim: "transparent"

  signal filterPicked(var filter)
  // The panel owns `expanded` (it keeps it across restarts).
  signal expandRequested(bool expanded)
  // Lists changed (added, renamed, recolored, deleted).
  signal edited()
  signal leaveRequested()
  signal settingsRequested()
  signal habitsRequested()

  readonly property var lists: {
    root.revision
    return root.db ? ListStore.lists(root.db) : []
  }
  readonly property bool editing: nameField.activeFocus || deleteConfirm.opened
  readonly property color dimmed: Qt.darker(foreground, 1.5)

  // Adding a list, or renaming the one with this id ("" for none).
  property bool adding: false
  property string renaming: ""
  property string fieldError: ""
  // The list the menu or the delete confirmation is about.
  property var menuList: null
  property var deleteList: null
  property point menuPoint: Qt.point(0, 0)
  // The collapsed row under the pointer, for its name.
  property var hoverList: null
  property real hoverY: 0

  width: expanded ? Style.space(170) : Style.space(40)

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("../i18n") }

  function colorOf(list) {
    return root.colors ? root.colors.color(list.color) : Commons.Color.accent
  }

  function pick(filter) {
    root.closeMenu()
    root.filterPicked(filter)
  }

  function startAdd() {
    root.closeMenu()
    root.renaming = ""
    root.fieldError = ""
    root.expandRequested(true)
    root.adding = true
    nameField.text = ""
    nameField.forceActiveFocus()
  }

  function startRename(list) {
    root.closeMenu()
    root.adding = false
    root.fieldError = ""
    root.expandRequested(true)
    root.renaming = list.id
    nameField.text = list.name
    nameField.forceActiveFocus()
    nameField.selectAll()
  }

  // Enter in the name field. A taken or blank name keeps the field open and
  // says why.
  function acceptName() {
    try {
      if (root.adding) {
        var id = ListStore.create(root.db, nameField.text)
        root.edited()
        root.filterPicked(id)
      } else {
        ListStore.rename(root.db, root.renaming, nameField.text)
        root.edited()
      }
    } catch (e) {
      root.fieldError = String(e.message).indexOf("already exists") !== -1 ? strings.t("listExists") : strings.t("listNameNeeded")
      return
    }
    root.stopName()
  }

  function stopName() {
    root.adding = false
    root.renaming = ""
    root.fieldError = ""
    nameField.text = ""
    nameField.focus = false
    root.leaveRequested()
  }

  function openMenu(list, anchor, px, py) {
    root.menuList = list
    root.menuPoint = anchor.mapToItem(menu.parent, px, py)
    menu.visible = true
  }

  function closeMenu() {
    menu.visible = false
  }

  function recolor(name) {
    ListStore.setColor(root.db, root.menuList.id, name)
    root.closeMenu()
    root.edited()
  }

  function askDelete() {
    root.deleteList = root.menuList
    root.closeMenu()
  }

  function confirmDelete() {
    var id = root.deleteList.id
    ListStore.remove(root.db, id)
    root.deleteList = null
    if (root.filter === id) root.filterPicked(null)
    root.edited()
  }

  // Tasks reload often (a click away from an edit saves a moment later), so
  // a reload only closes the menu when its list is gone; reopening the panel
  // calls reset() for the rest.
  onRevisionChanged: {
    if (!menu.visible) return
    var fresh = ListStore.lists(root.db).filter(function(l) { return l.id === root.menuList.id })
    if (fresh.length === 0) root.closeMenu()
    else root.menuList = fresh[0]
  }

  // The panel reopened: a menu or a name left open goes away.
  function reset() {
    root.closeMenu()
    if (!nameField.activeFocus) {
      root.adding = false
      root.renaming = ""
    }
  }

  component RailRow: Rectangle {
    id: railRow
    property var list: null
    property string label: ""
    property string glyph: ""
    property int count: -1
    readonly property bool selected: list ? root.filter === list.id : root.filter === null

    width: parent ? parent.width : 0
    height: Style.space(28)
    radius: Style.cornerRadius
    color: selected ? Qt.rgba(Commons.Color.accent.r, Commons.Color.accent.g, Commons.Color.accent.b, 0.15)
      : rowMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"

    Item {
      id: mark
      width: Style.space(28)
      height: parent.height

      Rectangle {
        visible: railRow.list !== null
        anchors.centerIn: parent
        width: Style.space(9)
        height: width
        radius: width / 2
        color: railRow.list ? root.colorOf(railRow.list) : "transparent"
      }

      Text {
        visible: railRow.list === null
        anchors.centerIn: parent
        text: railRow.glyph
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.body
      }
    }

    Text {
      visible: root.expanded
      anchors.left: mark.right
      anchors.right: countText.left
      anchors.rightMargin: Style.space(4)
      anchors.verticalCenter: parent.verticalCenter
      textFormat: Text.PlainText
      text: railRow.label
      elide: Text.ElideRight
      color: root.foreground
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
    }

    Text {
      id: countText
      visible: root.expanded && railRow.count > 0
      anchors.right: parent.right
      anchors.rightMargin: Style.space(8)
      anchors.verticalCenter: parent.verticalCenter
      textFormat: Text.PlainText
      text: Commons.I18n.formatNumber(railRow.count)
      color: root.dimmed
      font.family: root.fontFamily
      font.pixelSize: Style.font.caption
    }

    MouseArea {
      id: rowMouse
      anchors.fill: parent
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      acceptedButtons: Qt.LeftButton | Qt.RightButton
      onContainsMouseChanged: {
        if (containsMouse) {
          root.hoverList = { label: railRow.label, count: railRow.count }
          root.hoverY = railRow.mapToItem(root, 0, 0).y
        } else if (root.hoverList && root.hoverList.label === railRow.label) {
          root.hoverList = null
        }
      }
      onClicked: function(mouse) {
        if (mouse.button === Qt.RightButton) {
          if (railRow.list) root.openMenu(railRow.list, railRow, mouse.x, mouse.y)
        } else {
          root.pick(railRow.list ? railRow.list.id : null)
        }
      }
    }
  }

  Rectangle {
    anchors.fill: parent
    radius: Style.cornerRadius
    color: "transparent"
    border.width: Style.spacing.hairline
    border.color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)
  }

  // The habits, above the gear, open or collapsed.
  Item {
    id: habitsRow
    objectName: "habitsButton"
    anchors.left: parent.left
    anchors.right: parent.right
    anchors.bottom: gearRow.top
    anchors.leftMargin: Style.space(6)
    anchors.rightMargin: Style.space(6)
    height: Style.space(28)

    Rectangle {
      anchors.fill: parent
      radius: Style.cornerRadius
      color: habitsMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
    }

    Text {
      anchors.left: parent.left
      anchors.leftMargin: (Style.space(28) - width) / 2
      anchors.verticalCenter: parent.verticalCenter
      textFormat: Text.PlainText
      text: "\u{F08C9}"
      color: habitsMouse.containsMouse ? root.foreground : root.dimmed
      font.family: root.fontFamily
      font.pixelSize: Style.font.body
    }

    MouseArea {
      id: habitsMouse
      anchors.fill: parent
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      onClicked: {
        root.closeMenu()
        root.habitsRequested()
      }
    }
  }

  // The settings, at the foot of the rail, open or collapsed.
  Item {
    id: gearRow
    objectName: "settingsButton"
    anchors.left: parent.left
    anchors.right: parent.right
    anchors.bottom: parent.bottom
    anchors.margins: Style.space(6)
    height: Style.space(28)

    Rectangle {
      anchors.fill: parent
      radius: Style.cornerRadius
      color: gearMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
    }

    Text {
      anchors.left: parent.left
      anchors.leftMargin: (Style.space(28) - width) / 2
      anchors.verticalCenter: parent.verticalCenter
      textFormat: Text.PlainText
      text: "\u{F0493}"
      color: gearMouse.containsMouse ? root.foreground : root.dimmed
      font.family: root.fontFamily
      font.pixelSize: Style.font.body
    }

    MouseArea {
      id: gearMouse
      anchors.fill: parent
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      onClicked: {
        root.closeMenu()
        root.settingsRequested()
      }
    }
  }

  Column {
    id: column
    anchors.left: parent.left
    anchors.right: parent.right
    anchors.top: parent.top
    anchors.bottom: habitsRow.top
    anchors.margins: Style.space(6)
    spacing: Style.space(2)
    // Many lists stop above the habits and the gear instead of covering them.
    clip: true

    // Expand or collapse.
    Item {
      width: parent.width
      height: Style.space(28)

      Text {
        anchors.left: parent.left
        anchors.leftMargin: Style.space(8)
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: root.expanded ? "«" : "»"
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.body
      }

      Text {
        visible: root.expanded
        anchors.left: parent.left
        anchors.leftMargin: Style.space(28)
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: strings.t("lists").toUpperCase()
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption
        font.letterSpacing: 1
        font.bold: true
      }

      MouseArea {
        anchors.fill: parent
        cursorShape: Qt.PointingHandCursor
        onClicked: {
          root.closeMenu()
          root.expandRequested(!root.expanded)
          if (!root.expanded && nameField.activeFocus) root.stopName()
        }
      }
    }

    RailRow {
      glyph: "≡"
      label: strings.t("allTasks")
    }

    Repeater {
      model: root.lists

      RailRow {
        required property var modelData
        list: modelData
        label: modelData.name
        count: modelData.open
      }
    }

    // Below the lists: a new list's name, or the new name of the one being
    // renamed.
    TextField {
      id: nameField
      objectName: "listNameField"
      visible: root.expanded && (root.adding || root.renaming !== "")
      width: parent.width
      maximumLength: ListStore.MAX_NAME
      placeholderText: strings.t("newList")
      foreground: root.foreground
      accent: root.fieldError ? Commons.Color.urgent : Commons.Color.accent
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
      verticalPadding: Style.space(4)
      onTextChanged: root.fieldError = ""
      onAccepted: root.acceptName()
      Keys.onEscapePressed: function(event) {
        root.stopName()
        event.accepted = true
      }
    }

    Text {
      visible: root.fieldError !== "" && nameField.visible
      width: parent.width
      textFormat: Text.PlainText
      text: root.fieldError
      wrapMode: Text.Wrap
      color: Commons.Color.urgent
      font.family: root.fontFamily
      font.pixelSize: Style.font.caption
    }

    // + New list
    Item {
      visible: !nameField.visible
      width: parent.width
      height: Style.space(28)

      Text {
        anchors.left: parent.left
        anchors.leftMargin: Style.space(9)
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: root.expanded ? "+  " + strings.t("newList") : "+"
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      MouseArea {
        anchors.fill: parent
        cursorShape: Qt.PointingHandCursor
        onClicked: root.startAdd()
      }
    }
  }

  // A collapsed rail names the list under the pointer.
  Rectangle {
    visible: !root.expanded && root.hoverList !== null && !menu.visible
    x: root.width + Style.space(6)
    y: root.hoverY + Style.space(6)
    width: hoverText.implicitWidth + Style.space(16)
    height: Style.space(24)
    radius: Style.cornerRadius
    color: Commons.Color.tooltip.background
    border.width: Style.spacing.hairline
    border.color: Commons.Color.tooltip.border

    Text {
      id: hoverText
      anchors.centerIn: parent
      textFormat: Text.PlainText
      text: !root.hoverList ? ""
        : root.hoverList.count > 0 ? root.hoverList.label + " · " + Commons.I18n.formatNumber(root.hoverList.count) : root.hoverList.label
      color: Commons.Color.tooltip.text
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
    }
  }

  // Clicking anywhere else closes the menu.
  MouseArea {
    parent: root.dialogHost || root
    anchors.fill: parent
    visible: menu.visible
    z: 50
    acceptedButtons: Qt.AllButtons
    onPressed: root.closeMenu()
  }

  // In the same host as the dismiss layer and above it: left in the rail, the
  // layer (over the whole panel) would take every click meant for the menu.
  Rectangle {
    id: menu
    objectName: "listMenu"
    parent: root.dialogHost || root
    visible: false
    z: 60
    x: root.menuPoint.x
    y: root.menuPoint.y
    width: Style.space(160)
    height: menuColumn.implicitHeight + Style.space(8)
    radius: Style.cornerRadius
    color: Commons.Color.popups.background
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

    Column {
      id: menuColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)

      PopupMenuRow {
        text: strings.t("rename")
        onTriggered: root.startRename(root.menuList)
      }

      // The palette, the list's own color ringed.
      Row {
        height: Style.space(30)
        anchors.horizontalCenter: parent.horizontalCenter
        spacing: Style.space(6)

        Repeater {
          model: ListStore.COLORS

          Rectangle {
            id: swatch
            required property string modelData
            readonly property bool current: root.menuList !== null && root.menuList.color === modelData
            anchors.verticalCenter: parent.verticalCenter
            width: Style.space(16)
            height: width
            radius: width / 2
            color: root.colors ? root.colors.color(modelData) : Commons.Color.accent
            border.width: current ? Style.spaceReal(2) : 0
            border.color: root.foreground

            MouseArea {
              objectName: "listSwatch-" + swatch.modelData
              anchors.fill: parent
              anchors.margins: -Style.space(2)
              cursorShape: Qt.PointingHandCursor
              onClicked: root.recolor(swatch.modelData)
            }
          }
        }
      }

      PopupMenuRow {
        text: strings.t("delete")
        onTriggered: root.askDelete()
      }
    }
  }

  // Esc, a click outside it, or Cancel (picked by default) keep the list.
  ConfirmDialog {
    id: deleteConfirm
    objectName: "deleteListConfirm"
    parent: root.dialogHost || root
    anchors.fill: parent
    z: 70
    opened: root.deleteList !== null
    scrim: root.dialogScrim
    foreground: root.foreground
    fontFamily: root.fontFamily
    confirmText: strings.t("delete")
    cancelText: strings.t("cancel")
    message: root.deleteList ? strings.t("deleteListConfirm").arg(root.deleteList.name) + "\n" + strings.t("deleteListKeeps") : ""
    onOpenedChanged: {
      selectedIndex = 0
      if (opened) forceActiveFocus()
      else root.leaveRequested()
    }
    Keys.onPressed: function(event) {
      handleKey(event)
      event.accepted = true
    }
    onCanceled: root.deleteList = null
    onConfirmed: root.confirmDelete()
  }
}
