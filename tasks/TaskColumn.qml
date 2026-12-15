import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "TaskStore.js" as TaskStore

// The clicked day's tasks, beside the calendar: a field to add one, the open
// ones by priority (on today also the ones left behind on earlier days), and
// the completed ones folded away. Priority is the color of the box. Right
// click on a task changes its priority or deletes it.
Item {
  id: root

  property var db: null
  property string day: ""
  property string todayKey: ""
  property var labelLocale: Qt.locale()
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  // Bumped by the panel after any change, so the list and the calendar dots
  // reload together.
  property int revision: 0

  signal edited()
  signal leaveRequested()

  readonly property bool editing: input.activeFocus
  readonly property bool isToday: day !== "" && day === todayKey
  readonly property var tasks: {
    root.revision
    return root.db && root.day ? TaskStore.listDay(root.db, root.day, root.todayKey) : { overdue: [], open: [], done: [] }
  }
  readonly property int dayTotal: tasks.open.length + tasks.done.length
  readonly property color dimmed: Qt.darker(foreground, 1.5)

  property int newPriority: 0
  property bool showCompleted: false
  // null while the menu picks the priority of the next task.
  property var menuTask: null
  // Where the menu was asked for; its x/y bindings clamp it with the height
  // it has once the Delete row is in or out.
  property point menuPoint: Qt.point(0, 0)

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("../i18n") }

  function priorityColor(priority) {
    if (priority === 3) return Commons.Color.urgent
    if (priority === 2) return Commons.Color.warning
    if (priority === 1) return Commons.Color.accent
    return Qt.darker(root.foreground, 1.6)
  }

  function dateOf(key) {
    var parts = String(key).split("-")
    return new Date(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2]), 12)
  }

  function add() {
    if (input.text.trim() === "") return
    TaskStore.create(root.db, input.text, root.day, root.newPriority)
    input.text = ""
    root.edited()
  }

  function toggle(task) {
    TaskStore.setDone(root.db, task.id, !task.done)
    root.edited()
  }

  function openMenu(task, anchor, px, py) {
    root.menuTask = task
    root.menuPoint = anchor.mapToItem(root, px, py)
    menu.visible = true
  }

  function pickPriority(priority) {
    if (root.menuTask) {
      TaskStore.setPriority(root.db, root.menuTask.id, priority)
      root.edited()
    } else {
      root.newPriority = priority
    }
    menu.visible = false
  }

  function deleteMenuTask() {
    TaskStore.remove(root.db, root.menuTask.id)
    menu.visible = false
    root.edited()
  }

  onDayChanged: menu.visible = false
  // Reopening the panel bumps the revision, so a menu left open goes away too.
  onRevisionChanged: menu.visible = false

  component SectionLabel: Text {
    textFormat: Text.PlainText
    font.family: root.fontFamily
    font.pixelSize: Style.font.caption
    font.letterSpacing: 1
    font.bold: true
  }

  component TaskRow: Item {
    id: row
    required property var modelData
    readonly property var task: modelData
    property bool overdue: false

    width: parent ? parent.width : 0
    height: Style.space(30)

    Rectangle {
      anchors.fill: parent
      anchors.leftMargin: -Style.space(4)
      anchors.rightMargin: -Style.space(4)
      radius: Style.cornerRadius
      color: rowMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
    }

    MouseArea {
      id: rowMouse
      anchors.fill: parent
      hoverEnabled: true
      acceptedButtons: Qt.RightButton
      onClicked: function(mouse) { root.openMenu(row.task, row, mouse.x, mouse.y) }
    }

    Rectangle {
      id: box
      anchors.left: parent.left
      anchors.verticalCenter: parent.verticalCenter
      width: Style.space(15)
      height: width
      radius: Style.space(3)
      color: row.task.done ? Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.25) : "transparent"
      border.width: row.task.done ? 0 : Style.spaceReal(1.4)
      border.color: root.priorityColor(row.task.priority)

      Text {
        visible: row.task.done
        anchors.centerIn: parent
        text: "\u{F012C}"
        color: root.foreground
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption
      }

      MouseArea {
        anchors.fill: parent
        anchors.margins: -Style.space(6)
        cursorShape: Qt.PointingHandCursor
        onClicked: root.toggle(row.task)
      }
    }

    Text {
      anchors.left: box.right
      anchors.leftMargin: Style.space(12)
      anchors.right: dueLabel.visible ? dueLabel.left : parent.right
      anchors.rightMargin: Style.space(8)
      anchors.verticalCenter: parent.verticalCenter
      textFormat: Text.PlainText
      text: row.task.title
      elide: Text.ElideRight
      color: row.task.done ? Qt.darker(root.foreground, 2) : root.foreground
      font.strikeout: row.task.done
      font.family: root.fontFamily
      font.pixelSize: Style.font.body
    }

    Text {
      id: dueLabel
      visible: row.overdue
      anchors.right: parent.right
      anchors.verticalCenter: parent.verticalCenter
      textFormat: Text.PlainText
      text: root.dateOf(row.task.day).toLocaleDateString(root.labelLocale, "MMM d")
      color: Commons.Color.urgent
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
    }
  }

  Column {
    id: column
    anchors.fill: parent
    spacing: Style.space(12)

    Item {
      width: parent.width
      height: dayTitle.implicitHeight

      Text {
        id: dayTitle
        anchors.left: parent.left
        textFormat: Text.PlainText
        text: root.day ? root.dateOf(root.day).toLocaleDateString(root.labelLocale, "ddd, MMM d") : ""
        color: root.foreground
        font.family: root.fontFamily
        font.pixelSize: Style.font.title
        font.bold: true
      }

      Text {
        visible: root.dayTotal > 0
        anchors.right: parent.right
        anchors.baseline: dayTitle.baseline
        textFormat: Text.PlainText
        text: Commons.I18n.formatNumber(root.tasks.done.length) + "/" + Commons.I18n.formatNumber(root.dayTotal)
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }
    }

    Row {
      width: parent.width
      spacing: Style.space(6)

      TextField {
        id: input
        width: parent.width - priorityButton.width - parent.spacing
        anchors.verticalCenter: parent.verticalCenter
        placeholderText: strings.t("addTask")
        maximumLength: TaskStore.MAX_TITLE
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.add()
        Keys.onEscapePressed: function(event) {
          if (input.text !== "") input.text = ""
          else root.leaveRequested()
          event.accepted = true
        }
      }

      PanelActionButton {
        id: priorityButton
        anchors.verticalCenter: parent.verticalCenter
        iconText: "\u{F023B}"
        tooltipText: strings.t("priority")
        foreground: root.newPriority > 0 ? root.priorityColor(root.newPriority) : root.dimmed
        hoverColor: foreground
        fontFamily: root.fontFamily
        onClicked: root.openMenu(null, priorityButton, 0, priorityButton.height)
      }
    }

    Flickable {
      id: listScroll
      width: parent.width
      height: parent.height - y
      contentHeight: listColumn.implicitHeight
      clip: true
      boundsBehavior: Flickable.StopAtBounds

      Column {
        id: listColumn
        width: listScroll.width
        spacing: Style.space(2)

        SectionLabel {
          visible: root.tasks.overdue.length > 0
          topPadding: Style.space(6)
          bottomPadding: Style.space(4)
          text: strings.t("overdue").toUpperCase()
          color: Commons.Color.urgent
        }

        Repeater {
          model: root.tasks.overdue
          TaskRow { overdue: true }
        }

        SectionLabel {
          visible: root.isToday && root.tasks.open.length > 0
          topPadding: Style.space(root.tasks.overdue.length > 0 ? 12 : 6)
          bottomPadding: Style.space(4)
          text: strings.t("today").toUpperCase()
          color: root.dimmed
        }

        Repeater {
          model: root.tasks.open
          TaskRow {}
        }

        Item {
          visible: root.tasks.done.length > 0
          width: parent.width
          height: Style.space(36)

          Rectangle {
            anchors.top: parent.top
            anchors.topMargin: Style.space(8)
            width: parent.width
            height: Style.spacing.hairline
            color: root.foreground
            opacity: 0.1
          }

          Row {
            anchors.bottom: parent.bottom
            anchors.bottomMargin: Style.space(4)
            spacing: Style.space(6)

            Text {
              anchors.verticalCenter: parent.verticalCenter
              text: root.showCompleted ? "\u{F0140}" : "\u{F0142}"
              color: root.dimmed
              font.family: root.fontFamily
              font.pixelSize: Style.font.bodySmall
            }

            SectionLabel {
              anchors.verticalCenter: parent.verticalCenter
              text: strings.t("completed").toUpperCase()
              color: root.dimmed
            }
          }

          Text {
            anchors.right: parent.right
            anchors.bottom: parent.bottom
            anchors.bottomMargin: Style.space(4)
            textFormat: Text.PlainText
            text: Commons.I18n.formatNumber(root.tasks.done.length)
            color: root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.caption
          }

          MouseArea {
            anchors.fill: parent
            cursorShape: Qt.PointingHandCursor
            onClicked: root.showCompleted = !root.showCompleted
          }
        }

        Repeater {
          model: root.showCompleted ? root.tasks.done : []
          TaskRow {}
        }
      }
    }
  }

  // Clicking anywhere else closes the menu.
  MouseArea {
    anchors.fill: parent
    visible: menu.visible
    z: 9
    acceptedButtons: Qt.AllButtons
    onPressed: menu.visible = false
  }

  Rectangle {
    id: menu
    visible: false
    z: 10
    x: Math.max(0, Math.min(root.menuPoint.x, root.width - width))
    y: Math.max(0, Math.min(root.menuPoint.y, root.height - height))
    width: Style.space(150)
    height: menuColumn.implicitHeight + Style.space(8)
    radius: Style.cornerRadius
    color: Commons.Color.popups.background
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

    readonly property int currentPriority: root.menuTask ? root.menuTask.priority : root.newPriority

    Column {
      id: menuColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)

      Repeater {
        model: [3, 2, 1, 0]

        Rectangle {
          id: priorityRow
          required property int modelData
          width: parent.width
          height: Style.spacing.popupRowHeight
          radius: Style.cornerRadius
          color: priorityMouse.containsMouse ? Style.hoverFill : "transparent"

          Rectangle {
            id: swatch
            anchors.left: parent.left
            anchors.leftMargin: Style.space(8)
            anchors.verticalCenter: parent.verticalCenter
            width: Style.space(11)
            height: width
            radius: Style.space(2)
            color: "transparent"
            border.width: Style.spaceReal(1.4)
            border.color: root.priorityColor(priorityRow.modelData)
          }

          Text {
            anchors.left: swatch.right
            anchors.leftMargin: Style.space(10)
            anchors.verticalCenter: parent.verticalCenter
            textFormat: Text.PlainText
            text: strings.t(["priorityNone", "priorityLow", "priorityMedium", "priorityHigh"][priorityRow.modelData])
            color: Commons.Color.popups.text
            font.family: root.fontFamily
            font.pixelSize: Style.font.body
          }

          Text {
            visible: menu.currentPriority === priorityRow.modelData
            anchors.right: parent.right
            anchors.rightMargin: Style.space(8)
            anchors.verticalCenter: parent.verticalCenter
            text: "\u{F012C}"
            color: Commons.Color.accent
            font.family: root.fontFamily
            font.pixelSize: Style.font.body
          }

          MouseArea {
            id: priorityMouse
            anchors.fill: parent
            hoverEnabled: true
            cursorShape: Qt.PointingHandCursor
            onClicked: root.pickPriority(priorityRow.modelData)
          }
        }
      }

      Rectangle {
        visible: root.menuTask !== null
        width: parent.width
        height: visible ? Style.space(9) : 0
        color: "transparent"

        Rectangle {
          anchors.verticalCenter: parent.verticalCenter
          width: parent.width
          height: Style.spacing.hairline
          color: root.foreground
          opacity: 0.1
        }
      }

      PopupMenuRow {
        visible: root.menuTask !== null
        text: strings.t("delete")
        onTriggered: root.deleteMenuTask()
      }
    }
  }
}
