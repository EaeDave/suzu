import QtQuick
import QtQuick.Effects
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "TaskStore.js" as TaskStore
import "Repeat.js" as Repeat

// The clicked day's tasks, beside the calendar: a field to add one, the open
// ones by priority (on today also the ones left behind on earlier days), and
// the completed ones folded away. Priority is the color of the box. Right
// click on a task changes its priority, marks it Won't Do (closed, not done)
// or reopens it, or deletes it after a confirmation. The repeat button makes
// the next task repeat; a repeating task shows only on its next date.
Item {
  id: root

  property var db: null
  property string day: ""
  property string todayKey: ""
  property var labelLocale: Qt.locale()
  // The calendar's first weekday (0 = Sunday), so the weekly day chips match it.
  property int weekStart: 1
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  // Bumped by the panel after any change, so the list and the calendar dots
  // reload together.
  property int revision: 0

  signal edited()
  signal leaveRequested()

  // The confirmation holds the keyboard too, so the panel's Esc only cancels it.
  readonly property bool editing: input.activeFocus || deleteConfirm.opened
  readonly property bool isToday: day !== "" && day === todayKey
  readonly property var tasks: {
    root.revision
    return root.db && root.day ? TaskStore.listDay(root.db, root.day, root.todayKey) : { overdue: [], open: [], done: [] }
  }
  // Won't Do tasks are closed but not done: the header's count leaves them out
  // of both sides, so a day with one still reads as finished.
  readonly property int dayDone: tasks.done.filter(function(t) { return !t.wontDo }).length
  readonly property int dayTotal: tasks.open.length + dayDone
  readonly property color dimmed: Qt.darker(foreground, 1.5)

  property int newPriority: 0
  property bool showCompleted: false
  // null while the menu picks the priority of the next task.
  property var menuTask: null
  // Where the menu was asked for; its x/y bindings clamp it with the height
  // it has once the Delete row is in or out.
  property point menuPoint: Qt.point(0, 0)
  // The task the delete confirmation asks about; null while it is closed.
  property var deleteTask: null
  // Repeat of the next task: "" or a Repeat.KINDS entry, with the weekly days.
  property string newRepeat: ""
  property var newWeekdays: []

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

  function add(title) {
    if (title.trim() === "") return
    var rule = root.newRepeat ? Repeat.ruleFor(root.newRepeat, root.day, root.newWeekdays) : ""
    TaskStore.create(root.db, title, root.day, root.newPriority, rule)
    input.text = ""
    // A repeat is a deliberate choice per task; the next one starts without it.
    root.newRepeat = ""
    root.newWeekdays = []
    root.edited()
  }

  function toggle(task) {
    TaskStore.setDone(root.db, task.id, !task.done)
    root.edited()
  }

  function repeatKindLabel(kind) {
    return strings.t("repeat" + kind.charAt(0).toUpperCase() + kind.slice(1))
  }

  function repeatSummary() {
    if (root.newRepeat !== "weekly") return repeatKindLabel(root.newRepeat)
    var names = root.newWeekdays.slice().sort().map(function(d) { return root.labelLocale.dayName(d, Locale.ShortFormat) })
    return repeatKindLabel("weekly") + " · " + names.join(", ")
  }

  function pickRepeat(kind) {
    // Weekly always starts on the selected day's weekday, never on a stale pick.
    if (kind === "weekly" && root.newRepeat !== "weekly") root.newWeekdays = [root.dateOf(root.day).getDay()]
    root.newRepeat = kind
    if (kind !== "weekly") repeatMenu.visible = false
  }

  // The last weekday stays on: a weekly repeat needs at least one.
  function toggleWeekday(weekday) {
    var days = root.newWeekdays.slice()
    var at = days.indexOf(weekday)
    if (at === -1) days.push(weekday)
    else if (days.length > 1) days.splice(at, 1)
    root.newWeekdays = days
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

  function wontDoMenuTask() {
    TaskStore.setWontDo(root.db, root.menuTask.id)
    menu.visible = false
    root.edited()
  }

  function reopenMenuTask() {
    TaskStore.setDone(root.db, root.menuTask.id, false)
    menu.visible = false
    root.edited()
  }

  // Delete only asks; a misclick in the menu must not lose a task.
  function deleteMenuTask() {
    root.deleteTask = root.menuTask
    menu.visible = false
  }

  function confirmDelete() {
    TaskStore.remove(root.db, root.deleteTask.id)
    root.deleteTask = null
    root.edited()
  }

  function cancelDelete() {
    root.deleteTask = null
  }

  function closeMenus() {
    menu.visible = false
    repeatMenu.visible = false
  }

  // The repeat being set up belongs to the day it was picked on.
  onDayChanged: {
    closeMenus()
    root.deleteTask = null
    root.newRepeat = ""
    root.newWeekdays = []
  }
  // Reopening the panel bumps the revision, so a menu or a confirmation left
  // open goes away too; a stale confirmation would keep the keyboard blocked.
  onRevisionChanged: {
    closeMenus()
    root.deleteTask = null
  }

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
        text: row.task.wontDo ? "\u{F0156}" : "\u{F012C}"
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
      anchors.right: trailing.left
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

    Row {
      id: trailing
      anchors.right: parent.right
      anchors.verticalCenter: parent.verticalCenter
      spacing: Style.space(8)

      Text {
        visible: row.task.repeat !== ""
        anchors.verticalCenter: parent.verticalCenter
        text: "\u{F0456}"
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      Text {
        visible: row.overdue
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: root.dateOf(row.task.day).toLocaleDateString(root.labelLocale, "MMM d")
        color: Commons.Color.urgent
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }
    }
  }

  Column {
    id: column
    // Blurred behind the delete confirmation.
    layer.enabled: deleteConfirm.opened
    layer.effect: MultiEffect {
      blurEnabled: true
      blur: 1.0
      blurMax: 32
    }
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
        text: Commons.I18n.formatNumber(root.dayDone) + "/" + Commons.I18n.formatNumber(root.dayTotal)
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
        width: parent.width - repeatButton.width - priorityButton.width - parent.spacing * 2
        anchors.verticalCenter: parent.verticalCenter
        placeholderText: strings.t("addTask")
        maximumLength: TaskStore.MAX_TITLE
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.add(input.text)
        Keys.onEscapePressed: function(event) {
          if (input.text !== "") input.text = ""
          else root.leaveRequested()
          event.accepted = true
        }
      }

      PanelActionButton {
        id: repeatButton
        anchors.verticalCenter: parent.verticalCenter
        iconText: "\u{F0456}"
        tooltipText: strings.t("repeat")
        foreground: root.newRepeat ? Commons.Color.accent : root.dimmed
        hoverColor: foreground
        fontFamily: root.fontFamily
        onClicked: {
          var point = repeatButton.mapToItem(root, 0, repeatButton.height)
          repeatMenu.anchorPoint = point
          repeatMenu.visible = true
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

    // What the next task will repeat on, so the choice is visible while typing.
    Text {
      visible: root.newRepeat !== ""
      width: parent.width
      textFormat: Text.PlainText
      text: "\u{F0456}  " + (root.newRepeat ? root.repeatSummary() : "")
      elide: Text.ElideRight
      color: Commons.Color.accent
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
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

  // Esc, a click outside it, or Cancel (picked by default, so Enter cancels too)
  // leave the task alone.
  ConfirmDialog {
    id: deleteConfirm
    objectName: "deleteConfirm"
    anchors.fill: parent
    z: 20
    opened: root.deleteTask !== null
    scrim: "transparent"
    foreground: root.foreground
    fontFamily: root.fontFamily
    confirmText: strings.t("delete")
    cancelText: strings.t("cancel")
    message: !root.deleteTask ? ""
      : strings.t("deleteConfirm").arg(root.deleteTask.title)
        + (root.deleteTask.repeat && !root.deleteTask.done ? "\n" + strings.t("deleteRepeating") : "")
    onOpenedChanged: {
      selectedIndex = 0
      if (opened) forceActiveFocus()
      else root.leaveRequested()
    }
    Keys.onPressed: function(event) {
      handleKey(event)
      event.accepted = true
    }
    onCanceled: root.cancelDelete()
    onConfirmed: root.confirmDelete()
  }

  // Clicking anywhere else closes the menus.
  MouseArea {
    anchors.fill: parent
    visible: menu.visible || repeatMenu.visible
    z: 9
    acceptedButtons: Qt.AllButtons
    onPressed: root.closeMenus()
  }

  Rectangle {
    id: repeatMenu
    objectName: "repeatMenu"
    property point anchorPoint: Qt.point(0, 0)
    visible: false
    z: 10
    x: Math.max(0, Math.min(anchorPoint.x, root.width - width))
    y: Math.max(0, Math.min(anchorPoint.y, root.height - height))
    width: Style.space(220)
    height: repeatColumn.implicitHeight + Style.space(8)
    radius: Style.cornerRadius
    color: Commons.Color.popups.background
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

    Column {
      id: repeatColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)

      Repeater {
        model: [""].concat(Repeat.KINDS)

        PopupMenuRow {
          required property string modelData
          text: modelData === "" ? strings.t("repeatNone") : root.repeatKindLabel(modelData)
          checked: root.newRepeat === modelData
          onTriggered: root.pickRepeat(modelData)
        }
      }

      // Weekly picks its days; the order follows the week shown in the calendar.
      Row {
        visible: root.newRepeat === "weekly"
        height: visible ? Style.space(34) : 0
        anchors.horizontalCenter: parent.horizontalCenter
        spacing: Style.space(4)

        Repeater {
          model: 7

          Rectangle {
            id: weekdayChip
            required property int index
            readonly property int weekday: (index + root.weekStart) % 7
            readonly property bool on: root.newWeekdays.indexOf(weekday) !== -1
            anchors.verticalCenter: parent.verticalCenter
            width: Style.space(24)
            height: width
            radius: width / 2
            color: "transparent"
            border.width: Style.spacing.hairline
            border.color: on ? Commons.Color.accent : Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.25)

            Text {
              anchors.centerIn: parent
              textFormat: Text.PlainText
              text: root.labelLocale.dayName(weekdayChip.weekday, Locale.NarrowFormat)
              color: weekdayChip.on ? root.foreground : root.dimmed
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }

            MouseArea {
              anchors.fill: parent
              cursorShape: Qt.PointingHandCursor
              onClicked: root.toggleWeekday(weekdayChip.weekday)
            }
          }
        }
      }
    }
  }

  Rectangle {
    id: menu
    objectName: "taskMenu"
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
        visible: root.menuTask !== null && !root.menuTask.done
        text: strings.t("wontDo")
        onTriggered: root.wontDoMenuTask()
      }

      PopupMenuRow {
        visible: root.menuTask !== null && root.menuTask.done
        text: strings.t("reopen")
        onTriggered: root.reopenMenuTask()
      }

      PopupMenuRow {
        visible: root.menuTask !== null
        text: strings.t("delete")
        onTriggered: root.deleteMenuTask()
      }
    }
  }
}
