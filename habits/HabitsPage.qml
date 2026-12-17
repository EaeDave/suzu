import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "HabitStore.js" as HabitStore
import "../tasks/Icons.js" as Icons

// The habits, managed: every active one with its goal and days, its last 7
// days (full, partial or empty; a dot when off) and its streak, the archived
// folded below. + New and a click open the form; right click archives,
// restores or deletes (after a confirmation). ‹ or Esc steps back: from the
// form to the list, from the list out. Logging a day is in the task column.
FocusScope {
  id: root

  property var db: null
  property int revision: 0
  property string todayKey: ""
  property var labelLocale: Qt.locale()
  property int weekStart: 1
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  // Where the delete confirmation and the menu open, and the dim behind it.
  property Item dialogHost: null
  property color dialogScrim: "transparent"

  signal backRequested()
  signal edited()

  // null on the list; { id: "" } for a new habit, or the habit being changed.
  property var formHabit: null
  property bool showArchived: false
  property var menuHabit: null
  property var deleteHabit: null

  readonly property var active: { root.revision; return root.db ? HabitStore.habits(root.db, false) : [] }
  readonly property var archived: { root.revision; return root.db ? HabitStore.habits(root.db, true) : [] }
  // Read only while the page shows: every step in the task column bumps the
  // revision, and a long history makes this the costly read.
  readonly property var stats: { root.revision; return root.visible && root.db && root.todayKey ? HabitStore.weekAndStreak(root.db, root.todayKey) : ({}) }
  readonly property real dayCell: Style.space(26)
  readonly property real streakWidth: Style.space(44)
  readonly property color dimmed: Qt.darker(foreground, 1.5)
  readonly property bool busy: deleteConfirm.opened

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("../i18n") }

  // Back to the list, every time the page opens.
  function reset() {
    root.formHabit = null
    root.menuHabit = null
    root.deleteHabit = null
    root.forceActiveFocus()
  }

  function openNew() {
    root.menuHabit = null
    root.formHabit = { id: "" }
    form.load(null)
  }

  function openEdit(id) {
    var habit = HabitStore.habit(root.db, id)
    if (!habit) return
    root.menuHabit = null
    root.formHabit = habit
    form.load(habit)
  }

  function save(fields) {
    if (root.formHabit.id) HabitStore.update(root.db, root.formHabit.id, fields, root.todayKey)
    else HabitStore.create(root.db, fields, root.todayKey)
    root.formHabit = null
    root.forceActiveFocus()
    root.edited()
  }

  function back() {
    if (root.formHabit !== null) {
      root.formHabit = null
      root.forceActiveFocus()
    } else {
      root.backRequested()
    }
  }

  function daysText(days) {
    if (days.length === 7) return strings.t("everyDay")
    var ordered = []
    for (var i = 0; i < 7; i++) {
      var weekday = (i + root.weekStart) % 7
      if (days.indexOf(weekday) !== -1) ordered.push(root.labelLocale.dayName(weekday, Locale.ShortFormat))
    }
    return ordered.join(" ")
  }

  function goalText(habit) {
    var reminders = habit.times && habit.times.length > 0 ? " · \u{F009C} " + Commons.I18n.formatNumber(habit.times.length) : ""
    if (habit.mode === "once") return root.daysText(habit.days) + reminders
    var goal = Commons.I18n.formatNumber(habit.goal) + (habit.unit !== "" ? " " + habit.unit : "")
    return goal + " · " + root.daysText(habit.days) + reminders
  }

  function openMenu(habit, anchor, px, py) {
    var host = root.dialogHost || root
    root.menuHabit = habit
    var point = anchor.mapToItem(host, px, py)
    menu.x = Math.max(0, Math.min(point.x, host.width - menu.width))
    menu.y = Math.max(0, Math.min(point.y, host.height - menu.height))
  }

  function toggleArchived() {
    var habit = root.menuHabit
    root.menuHabit = null
    HabitStore.setArchived(root.db, habit.id, !habit.archived)
    root.edited()
  }

  function askDelete() {
    root.deleteHabit = root.menuHabit
    root.menuHabit = null
  }

  function confirmDelete() {
    HabitStore.remove(root.db, root.deleteHabit.id)
    root.deleteHabit = null
    root.edited()
  }

  function handleKey(event) {
    if (event.key !== Qt.Key_Escape) return
    if (root.menuHabit !== null) root.menuHabit = null
    else root.back()
    event.accepted = true
  }

  Keys.onPressed: function(event) { root.handleKey(event) }

  component Glyph: Text {
    textFormat: Text.PlainText
    color: root.foreground
    font.family: root.fontFamily
    font.pixelSize: Style.font.body
  }

  Item {
    id: header
    x: Style.space(12)
    y: Style.space(10)
    width: parent.width - Style.space(24)
    height: backGlyph.height

    // ‹ and the target the page opened from, one button back: from the form
    // to the list, from the list out.
    Item {
      objectName: "habitsBack"
      width: headerRow.width
      height: headerRow.height

      MouseArea {
        id: backMouse
        anchors.fill: parent
        anchors.margins: -Style.space(6)
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: root.back()
      }

      Row {
        id: headerRow
        spacing: Style.space(10)

        Glyph {
          id: backGlyph
          text: "\u{F0141}"
          color: backMouse.containsMouse ? root.foreground : root.dimmed
        }

        Glyph {
          objectName: "habitsIcon"
          text: "\u{F08C9}"
        }
      }
    }

    Glyph {
      objectName: "habitsNew"
      visible: root.formHabit === null
      anchors.right: parent.right
      text: "+ " + strings.t("new")
      color: newMouse.containsMouse ? root.foreground : root.dimmed
      font.pixelSize: Style.font.bodySmall

      MouseArea {
        id: newMouse
        anchors.fill: parent
        anchors.margins: -Style.space(6)
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: root.openNew()
      }
    }
  }

  HabitForm {
    id: form
    objectName: "habitForm"
    visible: root.formHabit !== null
    anchors.top: header.bottom
    anchors.topMargin: Style.space(22)
    anchors.horizontalCenter: parent.horizontalCenter
    width: Math.min(parent.width - Style.space(48), Style.space(460))
    height: parent.height - y
    foreground: root.foreground
    fontFamily: root.fontFamily
    labelLocale: root.labelLocale
    weekStart: root.weekStart
    onSaveRequested: fields => root.save(fields)
  }

  Flickable {
    visible: root.formHabit === null
    anchors.top: header.bottom
    anchors.topMargin: Style.space(18)
    anchors.horizontalCenter: parent.horizontalCenter
    width: Math.min(parent.width - Style.space(48), Style.space(460))
    height: parent.height - y
    contentHeight: list.implicitHeight
    clip: true
    boundsBehavior: Flickable.StopAtBounds

    Column {
      id: list
      width: parent.width
      spacing: Style.space(4)

      Text {
        objectName: "habitsEmpty"
        visible: root.active.length === 0
        topPadding: Style.space(20)
        textFormat: Text.PlainText
        text: strings.t("noHabits")
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      // The weekdays of the last 7 days, over the dots.
      Item {
        visible: root.active.length > 0
        width: list.width
        height: Style.space(18)

        Row {
          anchors.right: parent.right
          anchors.rightMargin: root.streakWidth

          Repeater {
            model: root.active.length > 0 && root.stats[root.active[0].id] ? root.stats[root.active[0].id].week : []

            Text {
              required property var modelData
              objectName: "habitsWeekday"
              width: root.dayCell
              horizontalAlignment: Text.AlignHCenter
              textFormat: Text.PlainText
              text: root.labelLocale.dayName(modelData.weekday, Locale.NarrowFormat)
              color: root.dimmed
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }
          }
        }
      }

      Repeater {
        model: root.active.concat(root.showArchived ? root.archived : [])

        Item {
          id: row
          required property var modelData
          readonly property var habit: modelData
          objectName: "habitsRow"
          width: list.width
          height: Style.space(44)
          opacity: habit.archived ? 0.55 : 1

          Rectangle {
            anchors.fill: parent
            anchors.leftMargin: -Style.space(6)
            anchors.rightMargin: -Style.space(6)
            radius: Style.cornerRadius
            color: rowMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
          }

          MouseArea {
            id: rowMouse
            anchors.fill: parent
            hoverEnabled: true
            acceptedButtons: Qt.LeftButton | Qt.RightButton
            cursorShape: Qt.PointingHandCursor
            onClicked: function(mouse) {
              if (mouse.button === Qt.RightButton) root.openMenu(row.habit, row, mouse.x, mouse.y)
              else root.openEdit(row.habit.id)
            }
          }

          Text {
            id: icon
            anchors.left: parent.left
            anchors.verticalCenter: parent.verticalCenter
            width: Style.space(20)
            horizontalAlignment: Text.AlignHCenter
            text: row.habit.icon !== "" ? Icons.glyph(row.habit.icon) : "\u{F08C9}"
            color: Commons.Color.accent
            font.family: root.fontFamily
            font.pixelSize: Style.font.iconLarge
          }

          Column {
            anchors.left: icon.right
            anchors.leftMargin: Style.space(10)
            anchors.right: week.visible ? week.left : parent.right
            anchors.rightMargin: week.visible ? Style.space(10) : 0
            anchors.verticalCenter: parent.verticalCenter
            spacing: Style.space(2)

            Text {
              width: parent.width
              textFormat: Text.PlainText
              text: row.habit.title
              elide: Text.ElideRight
              color: root.foreground
              font.family: root.fontFamily
              font.pixelSize: Style.font.body
            }

            Text {
              width: parent.width
              textFormat: Text.PlainText
              text: root.goalText(row.habit)
              elide: Text.ElideRight
              color: root.dimmed
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }
          }

          // The last 7 days: full when the goal was met, partly filled by
          // how much was done, empty when nothing, a dot when off.
          Row {
            id: week
            readonly property var stat: root.stats[row.habit.id]
            objectName: "habitsWeek"
            visible: !row.habit.archived && stat !== undefined
            anchors.right: streak.left
            anchors.verticalCenter: parent.verticalCenter

            Repeater {
              model: week.stat ? week.stat.week : []

              Item {
                id: dayDot
                required property var modelData
                objectName: "habitsDay-" + (modelData.off ? "off" : modelData.done ? "full" : modelData.fraction > 0 ? "partial" : "empty")
                width: root.dayCell
                height: root.dayCell

                Rectangle {
                  visible: dayDot.modelData.off
                  anchors.centerIn: parent
                  width: Style.space(4)
                  height: width
                  radius: width / 2
                  color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.25)
                }

                Rectangle {
                  visible: !dayDot.modelData.off
                  anchors.centerIn: parent
                  width: Style.space(18)
                  height: width
                  radius: width / 2
                  color: dayDot.modelData.done ? Commons.Color.accent : "transparent"
                  border.width: dayDot.modelData.done ? 0 : Style.spacing.hairline
                  border.color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.3)

                  Rectangle {
                    visible: !dayDot.modelData.done && dayDot.modelData.fraction > 0
                    anchors.centerIn: parent
                    width: parent.width * dayDot.modelData.fraction
                    height: width
                    radius: width / 2
                    color: Commons.Color.accent
                    opacity: 0.55
                  }
                }
              }
            }
          }

          Text {
            id: streak
            objectName: "habitsStreak"
            visible: week.visible
            anchors.right: parent.right
            anchors.verticalCenter: parent.verticalCenter
            width: root.streakWidth
            horizontalAlignment: Text.AlignRight
            textFormat: Text.PlainText
            text: week.stat ? "\u{F0238} " + Commons.I18n.formatNumber(week.stat.streak) : ""
            color: week.stat && week.stat.streak > 0 ? Commons.Color.accent : root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }
        }
      }

      Item {
        objectName: "habitsArchived"
        visible: root.archived.length > 0
        width: list.width
        height: Style.space(30)

        Row {
          anchors.verticalCenter: parent.verticalCenter
          spacing: Style.space(6)

          Glyph {
            text: root.showArchived ? "\u{F0140}" : "\u{F0142}"
            color: root.dimmed
            font.pixelSize: Style.font.bodySmall
          }

          Glyph {
            text: strings.t("archived") + "  " + Commons.I18n.formatNumber(root.archived.length)
            color: root.dimmed
            font.pixelSize: Style.font.bodySmall
          }
        }

        MouseArea {
          anchors.fill: parent
          cursorShape: Qt.PointingHandCursor
          onClicked: root.showArchived = !root.showArchived
        }
      }
    }
  }

  // Clicking anywhere else closes the menu.
  MouseArea {
    parent: root.dialogHost || root
    anchors.fill: parent
    visible: root.menuHabit !== null
    z: 79
    acceptedButtons: Qt.AllButtons
    onPressed: root.menuHabit = null
  }

  Rectangle {
    id: menu
    objectName: "habitsMenu"
    parent: root.dialogHost || root
    visible: root.menuHabit !== null
    z: 80
    width: Style.space(150)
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
        objectName: "habitsArchive"
        text: root.menuHabit && root.menuHabit.archived ? strings.t("restore") : strings.t("archive")
        onTriggered: root.toggleArchived()
      }

      PopupMenuRow {
        objectName: "habitsDelete"
        text: strings.t("delete")
        onTriggered: root.askDelete()
      }
    }
  }

  // Esc, a click outside it, or Cancel (picked by default) keep the habit.
  ConfirmDialog {
    id: deleteConfirm
    objectName: "habitDeleteConfirm"
    parent: root.dialogHost || root
    anchors.fill: parent
    z: 90
    opened: root.deleteHabit !== null
    scrim: root.dialogScrim
    foreground: root.foreground
    fontFamily: root.fontFamily
    confirmText: strings.t("delete")
    cancelText: strings.t("cancel")
    message: root.deleteHabit ? strings.t("deleteConfirm").arg(root.deleteHabit.title) + "\n" + strings.t("deleteHabitHistory") : ""
    onOpenedChanged: {
      selectedIndex = 0
      if (opened) forceActiveFocus()
      else root.forceActiveFocus()
    }
    Keys.onPressed: function(event) {
      handleKey(event)
      event.accepted = true
    }
    onCanceled: root.deleteHabit = null
    onConfirmed: root.confirmDelete()
  }
}
