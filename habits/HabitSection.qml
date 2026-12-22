import QtQuick
import Quickshell
import qs.Commons
import qs.Commons as Commons
import "../i18n"
import qs.Ui
import "HabitStore.js" as HabitStore
import "../tasks"
import "../tasks/Icons.js" as Icons
import "../sounds"

// The clicked day's habits, at the top of the task column: one line each with
// its progress ("5/12 copos") and a + that adds a step. Done ones go last and
// fade. Folded, the section is one line with the day's icons. A future day
// shows them without +. Right click: take a step back, set the amount, edit.
Column {
  id: root

  property var db: null
  property string day: ""
  property string todayKey: ""
  property int revision: 0
  property bool collapsed: false
  // A list filter is on: habits belong to no list, so they step aside.
  property bool filtered: false
  // Where the right click menu opens (the whole panel), so the task list's
  // clip never cuts it.
  property Item menuHost: null
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  property alias soundPlayer: sfx.player
  property alias soundOn: sfx.enabled
  property alias soundVolume: sfx.volume

  signal edited()
  signal collapseRequested(bool collapsed)
  signal editRequested(string habitId)
  signal soundPlayed(string name)

  readonly property var habits: {
    root.revision
    return root.db && root.day ? HabitStore.forDay(root.db, root.day) : []
  }
  readonly property int doneCount: habits.filter(function(h) { return h.done }).length
  readonly property bool future: day > todayKey
  readonly property color dimmed: Qt.darker(foreground, 1.5)
  // A step here is on its way in: the bar eases and the counts roll to it. Any
  // other change (another day, a sync) just shows.
  property bool stepping: false
  // The habit the right click menu is about; null while it is closed.
  property var menuHabit: null

  visible: !filtered && habits.length > 0
  // Hidden takes no room above the tasks.
  height: visible ? implicitHeight : 0
  spacing: Style.space(2)

  readonly property QtObject strings: Lang

  Sfx {
    id: sfx
    onPlayed: name => root.soundPlayed(name)
  }

  function changed() {
    root.stepping = true
    root.edited()
    root.stepping = false
  }

  function amountText(value) {
    return Lang.formatNumber(value)
  }

  function progressText(habit) {
    var text = root.amountText(habit.amount) + "/" + root.amountText(habit.goal)
    return habit.unit !== "" ? text + " " + habit.unit : text
  }

  // + adds a step; on a "once" habit it marks it done or not. Every step up
  // plays the complete sound; taking one back plays Won't do's.
  function press(habit) {
    var undo = habit.mode === "once" && habit.done
    if (habit.mode === "once") HabitStore.setAmount(root.db, habit.id, root.day, undo ? 0 : 1)
    else HabitStore.add(root.db, habit.id, root.day, habit.step)
    sfx.play(undo ? "wont-do" : "complete")
    root.changed()
  }

  function stepBack() {
    var habit = root.menuHabit
    root.closeMenu()
    if (habit.mode === "once") HabitStore.setAmount(root.db, habit.id, root.day, 0)
    else HabitStore.add(root.db, habit.id, root.day, -habit.step)
    sfx.play("wont-do")
    root.changed()
  }

  // Returns false (and keeps the field open) for a number that is not one.
  function applyAmount(text) {
    var value = Number(String(text).replace(",", "."))
    if (String(text).trim() === "" || !isFinite(value) || value < 0 || value > HabitStore.MAX_GOAL) return false
    if (value !== root.menuHabit.amount) sfx.play(value > root.menuHabit.amount ? "complete" : "wont-do")
    HabitStore.setAmount(root.db, root.menuHabit.id, root.day, value)
    root.closeMenu()
    root.changed()
    return true
  }

  function openMenu(habit, anchor, px, py) {
    var host = root.menuHost || root
    root.menuHabit = habit
    amountField.visible = false
    var point = anchor.mapToItem(host, px, py)
    menu.x = Math.max(0, Math.min(point.x, host.width - menu.width))
    menu.y = Math.max(0, Math.min(point.y, host.height - menu.height))
  }

  function closeMenu() {
    root.menuHabit = null
  }

  onDayChanged: closeMenu()
  onRevisionChanged: if (menuHabit && !habits.some(function(h) { return h.id === menuHabit.id })) closeMenu()

  // Header: fold, label, the day's icons when folded, done/total.
  Item {
    objectName: "habitsHeader"
    width: parent.width
    height: Style.space(28)

    Row {
      anchors.left: parent.left
      anchors.verticalCenter: parent.verticalCenter
      spacing: Style.space(6)

      Text {
        anchors.verticalCenter: parent.verticalCenter
        text: root.collapsed ? "\u{F0142}" : "\u{F0140}"
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      Text {
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: strings.t("habits").toUpperCase()
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption
        font.letterSpacing: 1
        font.bold: true
      }

      Item { width: Style.space(10); height: 1; visible: root.collapsed }

      Repeater {
        model: root.collapsed ? root.habits : []

        Text {
          required property var modelData
          objectName: "habitFoldedIcon"
          anchors.verticalCenter: parent.verticalCenter
          text: modelData.icon !== "" ? Icons.glyph(modelData.icon) : "\u{F08C9}"
          color: modelData.done ? root.dimmed : Commons.Color.accent
          opacity: modelData.done ? 0.6 : 1
          font.family: root.fontFamily
          font.pixelSize: Style.font.body
        }
      }
    }

    RollingText {
      rolls: root.stepping
      anchors.right: parent.right
      anchors.verticalCenter: parent.verticalCenter
      text: Lang.formatNumber(root.doneCount) + "/" + Lang.formatNumber(root.habits.length)
      color: root.dimmed
      font.family: root.fontFamily
      font.pixelSize: Style.font.caption
    }

    MouseArea {
      anchors.fill: parent
      cursorShape: Qt.PointingHandCursor
      onClicked: root.collapseRequested(!root.collapsed)
    }
  }

  Repeater {
    model: ScriptModel { values: root.collapsed ? [] : root.habits; objectProp: "id" }

    Item {
      id: row
      required property var modelData
      readonly property var habit: modelData
      objectName: "habitRow"
      width: root.width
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
        onClicked: function(mouse) { root.openMenu(row.habit, row, mouse.x, mouse.y) }
      }

      Text {
        id: icon
        anchors.left: parent.left
        anchors.verticalCenter: parent.verticalCenter
        width: Style.space(18)
        horizontalAlignment: Text.AlignHCenter
        text: row.habit.icon !== "" ? Icons.glyph(row.habit.icon) : "\u{F08C9}"
        color: row.habit.done ? root.dimmed : Commons.Color.accent
        opacity: row.habit.done ? 0.6 : 1
        font.family: root.fontFamily
        font.pixelSize: Style.font.iconLarge
      }

      Text {
        objectName: "habitTitle"
        anchors.left: icon.right
        anchors.leftMargin: Style.space(9)
        anchors.right: progress.left
        anchors.rightMargin: Style.space(10)
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: row.habit.title
        elide: Text.ElideRight
        color: row.habit.done ? Qt.darker(root.foreground, 2) : root.foreground
        font.family: root.fontFamily
        font.pixelSize: Style.font.body
      }

      Row {
        id: progress
        anchors.right: button.left
        anchors.rightMargin: Style.space(10)
        anchors.verticalCenter: parent.verticalCenter
        spacing: Style.space(10)

        RollingText {
          objectName: "habitProgress"
          visible: row.habit.mode === "goal"
          rolls: root.stepping
          anchors.verticalCenter: parent.verticalCenter
          text: root.progressText(row.habit)
          color: root.dimmed
          font.family: root.fontFamily
          font.pixelSize: Style.font.bodySmall
        }

        Rectangle {
          visible: row.habit.mode === "goal"
          anchors.verticalCenter: parent.verticalCenter
          width: Style.space(60)
          height: Style.space(3)
          radius: height / 2
          color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)

          Rectangle {
            width: parent.width * Math.min(1, row.habit.amount / row.habit.goal)
            Behavior on width { enabled: root.stepping; NumberAnimation { duration: Style.duration(280); easing.type: Easing.OutCubic } }
            height: parent.height
            radius: parent.radius
            color: row.habit.done ? root.dimmed : Commons.Color.accent
          }
        }
      }

      // + while open; ✓ once done. A "once" habit's ✓ undoes it; a goal's
      // takes a step back from the menu. A future day has no button.
      Rectangle {
        id: button
        objectName: "habitButton"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        width: root.future ? 0 : Style.space(22)
        visible: !root.future
        height: Style.space(18)
        radius: Style.cornerRadius
        color: row.habit.done ? Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.12)
          : buttonMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
        border.width: row.habit.done ? 0 : Style.spacing.hairline
        border.color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.3)

        Text {
          anchors.centerIn: parent
          text: row.habit.done ? "\u{F012C}" : "\u{F0415}"
          color: row.habit.done ? root.dimmed : root.foreground
          font.family: root.fontFamily
          font.pixelSize: Style.font.bodySmall
        }

        MouseArea {
          id: buttonMouse
          anchors.fill: parent
          anchors.margins: -Style.space(4)
          hoverEnabled: true
          enabled: !row.habit.done || row.habit.mode === "once"
          cursorShape: enabled ? Qt.PointingHandCursor : Qt.ArrowCursor
          onClicked: root.press(row.habit)
        }
      }
    }
  }

  // A line between the habits and the tasks.
  Item {
    width: parent.width
    height: Style.space(14)

    Rectangle {
      anchors.verticalCenter: parent.verticalCenter
      width: parent.width
      height: Style.spacing.hairline
      color: root.foreground
      opacity: 0.1
    }
  }

  // Clicking anywhere else closes the menu.
  MouseArea {
    parent: root.menuHost || root
    anchors.fill: parent
    visible: root.menuHabit !== null
    z: 79
    acceptedButtons: Qt.AllButtons
    onPressed: root.closeMenu()
  }

  Rectangle {
    id: menu
    objectName: "habitMenu"
    parent: root.menuHost || root
    visible: root.menuHabit !== null
    z: 80
    width: Style.space(170)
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
        objectName: "habitStepBack"
        visible: root.menuHabit !== null && root.menuHabit.amount > 0 && !root.future
        text: !root.menuHabit ? "" : root.menuHabit.mode === "once" ? strings.t("undo")
          : "\u2212" + root.amountText(root.menuHabit.step) + (root.menuHabit.unit !== "" ? " " + root.menuHabit.unit : "")
        onTriggered: root.stepBack()
      }

      PopupMenuRow {
        objectName: "habitSetAmount"
        visible: root.menuHabit !== null && root.menuHabit.mode === "goal" && !root.future && !amountField.visible
        text: strings.t("setAmount")
        onTriggered: {
          // Plain digits, so Enter on the untouched field reads back.
          amountField.text = String(root.menuHabit.amount)
          amountField.visible = true
          amountField.forceActiveFocus()
          amountField.selectAll()
        }
      }

      TextField {
        id: amountField
        objectName: "habitAmountField"
        visible: false
        width: parent.width
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.applyAmount(amountField.text)
        Keys.onEscapePressed: function(event) {
          root.closeMenu()
          event.accepted = true
        }
      }

      PopupMenuRow {
        objectName: "habitEdit"
        visible: root.menuHabit !== null
        text: strings.t("edit")
        onTriggered: {
          var id = root.menuHabit.id
          root.closeMenu()
          root.editRequested(id)
        }
      }
    }
  }
}
