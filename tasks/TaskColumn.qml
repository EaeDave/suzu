import QtQuick
import Quickshell
import qs.Commons
import qs.Commons as Commons
import "../i18n"
import qs.Ui
import "TaskStore.js" as TaskStore
import "Repeat.js" as Repeat
import "Icons.js" as Icons
import "../sounds"
import "../brand"

// The clicked day's tasks, beside the calendar: a field to add one, the open
// ones with the starred (important) first (on today also the ones left behind
// on earlier days), and the completed ones folded away. The box takes the
// task's list color. Right click on a task marks it Won't Do (closed, not
// done) or reopens it, or deletes it after a confirmation. The repeat button makes
// the next task repeat; a repeating task shows only on its next date. The time
// and reminder buttons give the next task an HH:MM and a warning before it.
// Clicking an open task loads it into the field: the menus
// then change that task as soon as something is picked, Enter saves the
// title and Esc drops the typed title and leaves.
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
  // The list filter (null for every task, or a list id), the lists, and a
  // list's color by id; the panel owns all three.
  property var listFilter: null
  property var lists: []
  property var listColor: function(listId) { return Commons.Color.accent }
  // Where the delete confirmation opens (the whole panel), and the dim behind it.
  property Item dialogHost: null
  property color dialogScrim: "transparent"
  // Shown above the day's tasks, inside their scroll (the habits); the panel
  // provides it.
  property Component listHeader: null
  // The day's holidays and commemorative dates (holidays/Holidays.js
  // entries), strongest first; the panel works them out.
  property var holidays: []

  // "<14:00" → "until 14:00" / "até 14h".
  function periodText(period) {
    if (!period) return ""
    var time = period.slice(1)
    return strings.t(period[0] === "<" ? "holidayUntil" : "holidayFrom").replace("%t", time).replace("%h", String(Number(time.slice(0, 2))))
  }

  signal edited()
  // A check here did the last of today's tasks, in any list.
  signal dayCleared()
  signal leaveRequested()
  // "New list" in the list menu: the rail takes the name.
  signal newListRequested()

  // The confirmation holds the keyboard too, so the panel's Esc only cancels it.
  readonly property bool editing: input.activeFocus || timeInput.activeFocus || deleteConfirm.opened || doneDateDialog.opened
  readonly property bool isToday: day !== "" && day === todayKey
  readonly property var tasks: {
    root.revision
    return root.db && root.day ? TaskStore.listDay(root.db, root.day, root.todayKey, root.listFilter, root.keepTaskId) : { overdue: [], open: [], done: [], doneHere: [] }
  }
  // Won't Do tasks are closed but not done: the header's count leaves them out
  // of both sides, so a day with one still reads as finished.
  readonly property int dayDone: tasks.done.filter(function(t) { return !t.wontDo }).length
  readonly property int dayTotal: tasks.open.length + dayDone
  // Completed shows the day's own done tasks, then the ones done on it but due
  // on another day; those stay out of the header's count.
  readonly property var completedRows: tasks.done.concat(tasks.doneHere)
  readonly property color dimmed: Qt.darker(foreground, 1.5)

  // Whether the next (or edited) task is starred.
  property bool newImportant: false
  property bool showCompleted: false
  // Completing, Won't Do and a confirmed delete each play their sound;
  // unchecking and cancelling stay quiet.
  property alias soundPlayer: sfx.player
  // From the settings: sounds on or off, and their volume (0 to 1).
  property alias soundOn: sfx.enabled
  property alias soundVolume: sfx.volume
  signal soundPlayed(string name)
  Sfx {
    id: sfx
    onPlayed: name => root.soundPlayed(name)
  }
  // Checked a moment ago and still in the list, by task id, as the id that
  // unchecks it: the row shows done, a click takes it back, and the list closes
  // up a little after the last check, so no row moves while several are being
  // checked. What it shows is saved at the click.
  property var closing: ({})
  // Whether one of them is part of today, and how much of them is left to see.
  property bool closingToday: false
  property real closingOpacity: 1
  // The list is closing up after a check: rows slide and counts roll. Any other
  // reload (another day, another filter) just shows.
  property bool settling: false
  // The task the right click menu is about; null while it is closed.
  property var menuTask: null
  // Where the menu was asked for; its x/y bindings clamp it with the height
  // it has once the Delete row is in or out.
  property point menuPoint: Qt.point(0, 0)
  // The task the delete confirmation asks about; null while it is closed.
  property var deleteTask: null
  // The late task the done date dialog asks about; null while it is closed.
  property var lateTask: null
  // Repeat of the next task: "" or a Repeat.KINDS entry, with the weekly days.
  property string newRepeat: ""
  property var newWeekdays: []
  // Time of the next task ("" for none) and its reminders as minutes before it,
  // ascending, at most TaskStore.MAX_REMINDERS (empty needs no time).
  property string newTime: ""
  property var newReminders: []
  // The next task's list: the filtered one, unless another is picked.
  property var newListId: listFilter
  // The next task's icon (an Icons.js key), "" for none.
  property string newIcon: ""
  // The open task loaded into the field, or null while adding. The new*
  // properties then show its values; what the add form held waits in
  // addDraft until the edit ends.
  property var editTask: null
  property var addDraft: null
  // Set by an edit's own save, so the revision it bumps keeps the edit and
  // its menus open; any other change ends the edit.
  property bool ownChange: false
  // The list row of the task being edited, for telling a click on it apart.
  property Item editRow: null
  // An edited task moved out of the filtered list stays in view until the
  // edit ends (and a moment after, as a click away reloads late).
  property string keepTaskId: ""
  // A click away saves the title at once but reloads the list a moment
  // later: reloading rebuilds the rows, and the row the click pressed would
  // lose its click.
  Timer {
    id: refreshLater
    interval: 400
    onTriggered: {
      root.keepTaskId = ""
      root.ownChange = true
      root.edited()
    }
  }

  readonly property QtObject strings: Lang

  function dateOf(key) {
    var parts = String(key).split("-")
    return new Date(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2]), 12)
  }

  function add(title) {
    if (title.trim() === "") return
    var rule = root.newRepeat ? Repeat.ruleFor(root.newRepeat, root.day, root.newWeekdays) : ""
    // A list deleted since it was picked leaves the task in none.
    var listId = root.listById(root.newListId) ? root.newListId : null
    TaskStore.create(root.db, title, root.day, root.newImportant, rule, root.newTime, root.newReminders, listId, root.newIcon)
    input.text = ""
    // A repeat, time, reminder and icon are deliberate choices per task; the
    // next one starts without them.
    root.newIcon = ""
    root.newRepeat = ""
    root.newWeekdays = []
    root.newTime = ""
    root.newReminders = []
    root.newListId = root.listFilter
    root.edited()
  }

  // A late task asks first whether it was done on its due day or today; the
  // rest check and uncheck at once.
  function toggle(task) {
    root.commitEdit()
    if (root.closing[task.id] !== undefined) root.takeBack(task)
    else if (task.done) {
      TaskStore.setDone(root.db, task.id, false)
      root.edited()
    } else if (task.day < root.todayKey) root.lateTask = task
    else root.close(task, false)
  }

  function finishLate(onDue) {
    root.close(root.lateTask, onDue)
    root.lateTask = null
  }

  function close(task, onDue) {
    var closed = TaskStore.setDone(root.db, task.id, true, undefined, onDue)
    sfx.play("complete")
    root.closeMenus()
    if (task.day <= root.todayKey) root.closingToday = true
    var next = Object.assign({}, root.closing)
    next[task.id] = closed
    root.closing = next
    root.closingOpacity = 1
    if (Style.duration(1) === 0) root.settle()
    else leave.restart()
  }

  function takeBack(task) {
    TaskStore.setDone(root.db, root.closing[task.id], false)
    var next = Object.assign({}, root.closing)
    delete next[task.id]
    root.closing = next
    leave.restart()
  }

  // Reloads the list without what was checked. The menus stay: one opened since
  // the check is not about it.
  function settle() {
    root.settling = true
    settled.restart()
    root.ownChange = true
    root.edited()
  }

  // Any reload ends it: what was checked is out of the list by then.
  function finishClosing() {
    var today = root.closingToday
    leave.stop()
    root.closing = ({})
    root.closingToday = false
    if (!today) return
    var progress = TaskStore.todayProgress(root.db, root.todayKey)
    if (progress.total > 0 && progress.done === progress.total) root.dayCleared()
  }

  SequentialAnimation {
    id: leave
    PropertyAction { target: root; property: "closingOpacity"; value: 1 }
    PauseAnimation { duration: Style.duration(330) }
    NumberAnimation { target: root; property: "closingOpacity"; to: 0; duration: Style.duration(90) }
    ScriptAction { script: root.settle() }
  }

  // Past the slide, which the list only starts when it lays itself out.
  Timer {
    id: settled
    interval: Style.duration(220) + 80
    onTriggered: root.settling = false
  }

  function isEditing(task) {
    return root.editTask !== null && root.editTask.id === task.id
  }

  // A closed task is history: it opens for editing only after Reopen.
  function startEdit(task) {
    // Clicking the row being edited keeps what is typed.
    if (task.done || root.isEditing(task)) return
    root.closeMenus()
    if (root.editTask === null)
      root.addDraft = { important: root.newImportant, time: root.newTime, reminders: root.newReminders, repeat: root.newRepeat, weekdays: root.newWeekdays, listId: root.newListId, icon: root.newIcon, text: input.text }
    var rule = task.repeat ? Repeat.parse(task.repeat) : null
    root.editTask = task
    root.newImportant = task.important
    root.newTime = task.time
    root.newReminders = task.reminders.slice()
    root.newRepeat = rule ? rule.kind : ""
    root.newWeekdays = rule && rule.weekdays ? rule.weekdays : []
    root.newListId = task.listId
    root.newIcon = task.icon
    input.text = task.title
    input.forceActiveFocus()
  }

  function stopEdit() {
    if (root.editTask === null) return
    var draft = root.addDraft
    root.editTask = null
    root.addDraft = null
    root.newImportant = draft.important
    root.newTime = draft.time
    root.newReminders = draft.reminders
    root.newRepeat = draft.repeat
    root.newWeekdays = draft.weekdays
    root.newListId = draft.listId
    root.newIcon = draft.icon
    input.text = draft.text
    if (root.keepTaskId) refreshLater.restart()
  }

  // Saves fields of the task being edited; nothing while adding.
  function saveEdit(fields) {
    if (root.editTask === null) return
    TaskStore.update(root.db, root.editTask.id, fields)
    // A new repeat can move it to another day; later rules count from there.
    root.editTask = TaskStore.find(root.db, root.editTask.id)
    root.ownChange = true
    root.edited()
  }

  function saveRepeat() {
    root.saveEdit({ repeat: root.newRepeat ? Repeat.ruleFor(root.newRepeat, root.editTask ? root.editTask.day : root.day, root.newWeekdays) : "" })
  }

  // Esc in the field: closes the icon grid (the typed title stays), else
  // leaves an edit (the typed title goes), else clears the text, else hands
  // the keyboard back to the calendar.
  function cancelInput() {
    if (iconMenu.visible) root.closeMenus()
    else if (root.editTask !== null) root.stopEdit()
    else if (input.text !== "") input.text = ""
    else root.leaveRequested()
  }

  // Leaving an edit by clicking away saves the typed title (a blank one keeps
  // the old title), as TickTick does; only Esc drops it. `later` holds the
  // list reload back until the click that caused it is done.
  function commitEdit(later) {
    if (root.editTask === null) return
    var changed = input.text.trim() !== "" && input.text !== root.editTask.title
    if (changed && later) {
      TaskStore.update(root.db, root.editTask.id, { title: input.text })
      refreshLater.restart()
    } else if (changed) {
      root.saveEdit({ title: input.text })
    }
    root.stopEdit()
  }

  function inside(item, x, y) {
    if (!item || !item.visible) return false
    var p = item.mapFromItem(root, x, y)
    return p.x >= 0 && p.y >= 0 && p.x < item.width && p.y < item.height
  }

  // A press at (x, y) in this column's coordinates, from anywhere in the
  // panel: outside the field, its buttons, their menus and the edited row,
  // it ends the edit.
  function pressedAt(x, y) {
    if (root.editTask === null) return
    var keep = [formRow, timeMenu, remindMenu, repeatMenu, menu, listMenu, iconMenu, root.editRow]
    for (var i = 0; i < keep.length; i++) if (root.inside(keep[i], x, y)) return
    root.commitEdit(true)
  }

  // Enter: adds a task, or saves the edited title and leaves the edit.
  function accept(text) {
    if (root.editTask === null) {
      root.add(text)
      return
    }
    if (text.trim() === "") return
    root.saveEdit({ title: text })
    root.stopEdit()
  }

  function repeatKindLabel(kind) {
    return strings.t("repeat" + kind.charAt(0).toUpperCase() + kind.slice(1))
  }

  function repeatSummary() {
    if (root.newRepeat !== "weekly") return repeatKindLabel(root.newRepeat)
    var names = root.newWeekdays.slice().sort().map(function(d) { return root.labelLocale.dayName(d, Locale.ShortFormat) })
    return repeatKindLabel("weekly") + " · " + names.join(", ")
  }

  function remindLabel(offset) {
    if (offset === 0) return strings.t("remindAtTime")
    if (offset === 60) return strings.t("remindHour")
    if (offset === 1440) return strings.t("remindDay")
    return strings.t("remindMinutes").arg(offset)
  }

  function remindShortLabel(offset) {
    if (offset === 0) return strings.t("remindAtTime")
    if (offset === 60) return strings.t("remindShortHour")
    if (offset === 1440) return strings.t("remindShortDay")
    return strings.t("remindShortMinutes").arg(offset)
  }

  function remindersSummary() {
    if (root.newReminders.length === 1) return root.remindLabel(root.newReminders[0])
    return root.newReminders.map(root.remindShortLabel).join(", ")
  }

  // Picking a time warns at that time unless reminders were already chosen
  // (an edited task that had a time keeps its choice, "no reminder"
  // included); clearing it drops them, as they have nothing to count from.
  function setTime(time) {
    var hadTime = root.editTask !== null && root.editTask.time !== ""
    root.newTime = time
    if (time === "") root.newReminders = []
    else if (root.newReminders.length === 0 && !hadTime) root.newReminders = [0]
    root.saveEdit({ time: root.newTime, reminders: root.newReminders })
  }

  function openTimeMenu() {
    root.closeMenus()
    timeMenu.anchorPoint = timeButton.mapToItem(root, 0, timeButton.height)
    timeInput.text = root.newTime
    timeMenu.visible = true
    timeInput.forceActiveFocus()
    timeInput.selectAll()
  }

  // Enter keeps only a complete, valid time; anything else leaves the menu open.
  function applyTimeInput() {
    if (!TaskStore.TIME_PATTERN.test(timeInput.text)) return
    root.setTime(timeInput.text)
    root.closeMenus()
  }

  function clearTime() {
    root.setTime("")
    root.closeMenus()
  }

  // The menu stays open to pick several; past the limit a new one is refused.
  function toggleRemind(offset) {
    var list = root.newReminders.slice()
    var at = list.indexOf(offset)
    if (at !== -1) list.splice(at, 1)
    else if (list.length < TaskStore.MAX_REMINDERS) list.push(offset)
    else return
    root.newReminders = list.sort(function(a, b) { return a - b })
    root.saveEdit({ reminders: root.newReminders })
  }

  function clearReminders() {
    root.newReminders = []
    root.saveEdit({ reminders: [] })
    root.closeMenus()
  }

  function pickRepeat(kind) {
    var same = kind === root.newRepeat
    // Weekly always starts on the task's weekday, never on a stale pick.
    if (kind === "weekly" && !same) root.newWeekdays = [root.dateOf(root.editTask ? root.editTask.day : root.day).getDay()]
    root.newRepeat = kind
    if (kind !== "weekly") repeatMenu.visible = false
    // The same kind again keeps the rule (a monthly on the 31st stays on it).
    if (!same) root.saveRepeat()
  }

  // The last weekday stays on: a weekly repeat needs at least one.
  function toggleWeekday(weekday) {
    var days = root.newWeekdays.slice()
    var at = days.indexOf(weekday)
    if (at === -1) days.push(weekday)
    else if (days.length > 1) days.splice(at, 1)
    else return
    root.newWeekdays = days
    root.saveRepeat()
  }

  function openMenu(task, anchor, px, py) {
    root.menuTask = task
    root.menuPoint = anchor.mapToItem(root, px, py)
    menu.visible = true
  }

  // The star button: stars the next task, or the edited one at once.
  function toggleImportant() {
    root.newImportant = !root.newImportant
    root.saveEdit({ important: root.newImportant })
  }

  function wontDoMenuTask() {
    root.commitEdit()
    TaskStore.setWontDo(root.db, root.menuTask.id)
    sfx.play("wont-do")
    menu.visible = false
    root.edited()
  }

  function reopenMenuTask() {
    root.commitEdit()
    TaskStore.setDone(root.db, root.menuTask.id, false)
    menu.visible = false
    root.edited()
  }

  function listById(listId) {
    for (var i = 0; i < root.lists.length; i++) if (root.lists[i].id === listId) return root.lists[i]
    return null
  }

  // The list menu: the next task's list, or the edited one's.
  function pickList(listId) {
    root.newListId = listId
    if (root.editTask !== null && root.listFilter !== null && listId !== root.listFilter)
      root.keepTaskId = root.editTask.id
    root.saveEdit({ listId: listId })
    listMenu.visible = false
  }

  // The icon grid: the next task's icon, or the edited one's at once.
  function openIconMenu() {
    root.closeMenus()
    iconMenu.anchorPoint = input.mapToItem(root, 0, input.height + Style.space(4))
    iconMenu.visible = true
    // The field holds the keyboard, so Esc reaches it and closes the grid.
    input.forceActiveFocus()
  }

  function pickIcon(key) {
    root.newIcon = key
    root.saveEdit({ icon: key })
    iconMenu.visible = false
  }

  // A deleted list can no longer take the next task.
  onListsChanged: {
    if (root.newListId !== null && !root.listById(root.newListId)) root.newListId = null
    if (root.addDraft && root.addDraft.listId !== null && !root.listById(root.addDraft.listId)) root.addDraft.listId = null
  }

  function requestNewList() {
    listMenu.visible = false
    root.newListRequested()
  }

  // A new filter is where the next task goes; an edit keeps its own list.
  onListFilterChanged: {
    if (root.editTask === null) root.newListId = root.listFilter
    else if (root.addDraft) root.addDraft.listId = root.listFilter
  }

  // Delete only asks; a misclick in the menu must not lose a task.
  function deleteMenuTask() {
    root.deleteTask = root.menuTask
    menu.visible = false
  }

  function confirmDelete() {
    TaskStore.remove(root.db, root.deleteTask.id)
    sfx.play("delete")
    root.deleteTask = null
    root.edited()
  }

  function cancelDelete() {
    root.deleteTask = null
  }

  function closeMenus() {
    menu.visible = false
    repeatMenu.visible = false
    remindMenu.visible = false
    listMenu.visible = false
    iconMenu.visible = false
    // Back to the title field, which is where a task is being typed.
    if (timeMenu.visible) input.forceActiveFocus()
    timeMenu.visible = false
  }

  // The repeat being set up belongs to the day it was picked on. Checks still
  // closing are done with now: the same repeating task may be open on this day.
  onDayChanged: {
    root.settling = false
    if (Object.keys(root.closing).length > 0) root.edited()
    closeMenus()
    stopEdit()
    root.deleteTask = null
    root.lateTask = null
    root.newRepeat = ""
    root.newWeekdays = []
  }
  // Reopening the panel bumps the revision, so a menu, a confirmation or an
  // edit left open goes away too; a stale confirmation would keep the
  // keyboard blocked. An edit's own save keeps all of them.
  onRevisionChanged: {
    root.finishClosing()
    if (root.ownChange) {
      root.ownChange = false
      return
    }
    closeMenus()
    stopEdit()
    root.deleteTask = null
    root.lateTask = null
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
    readonly property bool editingThis: root.isEditing(task)
    readonly property bool closing: root.closing[task.id] !== undefined
    readonly property bool closed: task.done || closing
    readonly property color doneColor: Qt.darker(root.foreground, 2)
    // How much of the check is drawn and how far the pen is through the title.
    property real checked: closed ? 1 : 0
    property real struck: closed ? 1 : 0
    Behavior on checked { NumberAnimation { duration: Style.duration(row.closed ? 160 : 120); easing.type: Easing.InOutQuad } }
    Behavior on struck {
      SequentialAnimation {
        PauseAnimation { duration: Style.duration(row.closed ? 50 : 0) }
        NumberAnimation { duration: Style.duration(row.closed ? 210 : 140); easing.type: Easing.InOutQuad }
      }
    }
    onClosingChanged: if (closing && Style.duration(1) > 0) echo.restart()
    onEditingThisChanged: if (editingThis) root.editRow = row
    Component.onCompleted: if (editingThis) root.editRow = row

    width: parent ? parent.width : 0
    height: Style.space(30)
    opacity: closing ? root.closingOpacity : 1

    Rectangle {
      anchors.fill: parent
      anchors.leftMargin: -Style.space(4)
      anchors.rightMargin: -Style.space(4)
      radius: Style.cornerRadius
      // A light accent tint and an accent bar on the left mark the task
      // being edited.
      color: row.editingThis ? Qt.rgba(Commons.Color.accent.r, Commons.Color.accent.g, Commons.Color.accent.b, 0.12)
        : rowMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"

      Rectangle {
        visible: row.editingThis
        width: Style.space(3)
        height: parent.height
        radius: width / 2
        color: Commons.Color.accent
      }
    }

    // Left click edits an open task; right click opens its menu.
    MouseArea {
      id: rowMouse
      anchors.fill: parent
      hoverEnabled: true
      acceptedButtons: Qt.LeftButton | Qt.RightButton
      cursorShape: row.closed ? Qt.ArrowCursor : Qt.PointingHandCursor
      onClicked: function(mouse) {
        if (row.closing) return
        if (mouse.button === Qt.RightButton) root.openMenu(row.task, row, mouse.x, mouse.y)
        else root.startEdit(row.task)
      }
    }

    // The box's own outline, going out from it once.
    Rectangle {
      id: echoed
      property real gone: 1
      readonly property real grown: Style.space(5) * (1 - Math.pow(1 - gone, 2.6))
      visible: gone < 1
      anchors.fill: box
      anchors.margins: -grown
      radius: box.radius + grown / 2
      color: "transparent"
      opacity: 0.75 * Math.pow(1 - gone, 1.5)
      border.width: Style.spacing.hairline
      border.color: box.tint

      NumberAnimation { id: echo; target: echoed; property: "gone"; from: 0; to: 1; duration: Style.duration(480) }
    }

    Rectangle {
      id: box
      // Its list's color; gray in no list.
      readonly property color tint: row.task.listId !== null ? root.listColor(row.task.listId) : Qt.darker(root.foreground, 1.6)
      anchors.left: parent.left
      anchors.verticalCenter: parent.verticalCenter
      width: Style.space(15)
      height: width
      radius: Style.space(3)
      // Done is a lighter box with ✓; Won't Do a darker one with ✕.
      color: Qt.alpha(root.foreground, (row.task.wontDo ? 0.12 : 0.25) * row.checked)
      border.width: row.checked < 1 ? Style.spaceReal(1.4) : 0
      border.color: Qt.alpha(tint, tint.a * (1 - row.checked))

      // Shown from the left on: a check only ever goes right, so it draws itself.
      Item {
        visible: row.checked > 0
        width: parent.width * row.checked
        height: parent.height
        clip: row.checked < 1

        Text {
          // On a whole pixel, as a centered anchor would be, or it blurs.
          x: Math.round((box.width - width) / 2)
          anchors.verticalCenter: parent.verticalCenter
          text: row.task.wontDo ? "\u{F0156}" : "\u{F012C}"
          color: row.task.wontDo ? root.dimmed : root.foreground
          font.family: root.fontFamily
          font.pixelSize: Style.font.caption
        }
      }

      MouseArea {
        anchors.fill: parent
        anchors.margins: -Style.space(6)
        cursorShape: Qt.PointingHandCursor
        onClicked: root.toggle(row.task)
      }
    }

    // The task's icon, in the title's color and fading with it; none leaves
    // no gap.
    Text {
      id: rowIcon
      objectName: "taskIcon"
      visible: text !== ""
      anchors.left: box.right
      anchors.leftMargin: Style.space(12)
      anchors.verticalCenter: parent.verticalCenter
      text: Icons.glyph(row.task.icon)
      color: Util.mix(root.foreground, row.doneColor, row.struck)
      opacity: row.task.wontDo ? 0.6 : 1
      font.family: root.fontFamily
      font.pixelSize: Style.font.iconLarge
    }

    // Struck through means done; Won't Do is not struck, only fainter, so
    // the two read apart at a glance.
    Text {
      id: title
      objectName: "taskTitle"
      anchors.left: rowIcon.visible ? rowIcon.right : box.right
      anchors.leftMargin: Style.space(rowIcon.visible ? 8 : 12)
      anchors.verticalCenter: parent.verticalCenter
      // As wide as the title, up to the room left before the star and the
      // trailing icons, so the star sits right after it.
      width: Math.min(implicitWidth, trailing.x - x - Style.space(8) - (star.visible ? star.width + star.anchors.leftMargin : 0))
      textFormat: Text.PlainText
      text: row.task.title
      elide: Text.ElideRight
      color: row.closed ? row.doneColor : root.foreground
      opacity: pen.active ? 0 : row.task.wontDo ? 0.6 : 1
      font.strikeout: row.closed && !row.task.wontDo
      font.family: root.fontFamily
      font.pixelSize: Style.font.body
    }

    // In the title's place while the pen goes through it: what it passed is
    // struck and dim, what is ahead still bright.
    Loader {
      id: pen
      active: row.struck > 0 && row.struck < 1
      anchors.fill: title

      sourceComponent: Item {
        id: line
        readonly property real at: width * row.struck

        Item {
          width: line.at
          height: parent.height
          clip: true

          Text {
            width: title.width
            textFormat: Text.PlainText
            text: title.text
            elide: title.elide
            color: row.doneColor
            font.strikeout: true
            font.family: root.fontFamily
            font.pixelSize: Style.font.body
          }
        }
        Item {
          x: line.at
          width: parent.width - x
          height: parent.height
          clip: true

          Text {
            x: -parent.x
            width: title.width
            textFormat: Text.PlainText
            text: title.text
            elide: title.elide
            color: root.foreground
            font.family: root.fontFamily
            font.pixelSize: Style.font.body
          }
        }
      }
    }

    Text {
      id: star
      objectName: "taskStar"
      visible: row.task.important
      anchors.left: title.right
      anchors.leftMargin: Style.space(6)
      anchors.verticalCenter: parent.verticalCenter
      text: "\u{F04CE}"
      color: Commons.Color.accent
      opacity: 1 - 0.6 * row.struck
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
    }

    Row {
      id: trailing
      anchors.right: parent.right
      anchors.verticalCenter: parent.verticalCenter
      spacing: Style.space(8)
      opacity: row.task.wontDo ? 0.6 : 1

      Text {
        visible: row.task.repeat !== ""
        anchors.verticalCenter: parent.verticalCenter
        text: "\u{F0456}"
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      Text {
        visible: row.task.reminders.length > 0
        anchors.verticalCenter: parent.verticalCenter
        text: "\u{F009C}"
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      Text {
        visible: row.task.time !== ""
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: row.task.time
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

      // Done on another day than it was due: when.
      Text {
        objectName: "doneOnLabel"
        visible: row.task.done && !row.task.wontDo && !row.task.doneHere && row.task.doneOn !== "" && row.task.doneOn !== row.task.day
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: visible ? strings.t("doneOn").arg(root.dateOf(row.task.doneOn).toLocaleDateString(root.labelLocale, "MMM d")) : ""
        color: Commons.Color.warning
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      // Done on this day but due on another: when it was due.
      Text {
        objectName: "dueOnLabel"
        visible: !!row.task.doneHere
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: visible ? strings.t("dueOn").arg(root.dateOf(row.task.day).toLocaleDateString(root.labelLocale, "MMM d")) : ""
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }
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

      RollingText {
        visible: root.dayTotal > 0
        rolls: root.settling
        anchors.right: parent.right
        anchors.baseline: dayTitle.baseline
        text: Lang.formatNumber(root.dayDone) + "/" + Lang.formatNumber(root.dayTotal)
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }
    }

    // One line per holiday or date: the kind and name, the scope on the
    // right, the law under it.
    Column {
      objectName: "holidayLines"
      visible: root.holidays.length > 0
      width: parent.width
      spacing: Style.space(4)

      Repeater {
        model: root.holidays

        Item {
          id: holidayLine
          required property var modelData
          readonly property bool strong: modelData.kind === "holiday"
          readonly property color tint: strong ? Commons.Color.accent : root.dimmed
          width: parent.width
          height: holidayText.height + (lawText.visible ? lawText.height : 0)

          Rectangle {
            id: holidayMark
            y: (holidayText.font.pixelSize * 1.3 - height) / 2
            width: Style.space(holidayLine.strong ? 4 : 5)
            height: width
            radius: width / 2
            color: holidayLine.strong ? holidayLine.tint : "transparent"
            border.width: holidayLine.strong ? 0 : Style.spacing.hairline
            border.color: holidayLine.tint
          }

          Text {
            id: holidayText
            objectName: "holidayLine"
            x: Style.space(12)
            width: parent.width - x - scopeText.implicitWidth - Style.space(8)
            textFormat: Text.PlainText
            wrapMode: Text.Wrap
            text: strings.t("holidayKind_" + holidayLine.modelData.kind) + ": " + holidayLine.modelData.name
              + (holidayLine.modelData.period ? " (" + root.periodText(holidayLine.modelData.period) + ")" : "")
            color: holidayLine.tint
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }

          Text {
            id: scopeText
            anchors.right: parent.right
            anchors.top: parent.top
            textFormat: Text.PlainText
            text: strings.t("holidayScope_" + holidayLine.modelData.scope)
            color: root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.caption
          }

          Text {
            id: lawText
            visible: holidayLine.modelData.law !== ""
            anchors.top: holidayText.bottom
            x: holidayText.x
            width: parent.width - x
            textFormat: Text.PlainText
            wrapMode: Text.Wrap
            text: holidayLine.modelData.law
            color: root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.caption
          }
        }
      }
    }

    Row {
      id: formRow
      width: parent.width
      spacing: Style.space(6)

      TextField {
        id: input
        objectName: "taskInput"
        width: parent.width - timeButton.width - remindButton.width - repeatButton.width - importantButton.width - listButton.width - parent.spacing * 5
        anchors.verticalCenter: parent.verticalCenter
        placeholderText: strings.t("addTask")
        maximumLength: TaskStore.MAX_TITLE
        foreground: root.foreground
        font.family: root.fontFamily
        // Room for the icon slot at the start of the field.
        leftPadding: iconSlot.x + iconSlot.width + Style.space(8)
        onAccepted: root.accept(input.text)
        Keys.onEscapePressed: function(event) {
          root.cancelInput()
          event.accepted = true
        }

        // The next (or edited) task's icon, or a faint face to pick one.
        Rectangle {
          id: iconSlot
          objectName: "iconSlot"
          x: Style.space(4)
          anchors.verticalCenter: parent.verticalCenter
          height: parent.height - Style.space(8)
          width: height
          radius: Style.cornerRadius
          color: root.newIcon !== "" ? Qt.rgba(Commons.Color.accent.r, Commons.Color.accent.g, Commons.Color.accent.b, 0.14)
            : slotMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"

          Text {
            anchors.centerIn: parent
            text: root.newIcon !== "" ? Icons.glyph(root.newIcon) : "\u{F01F2}"
            color: root.newIcon !== "" ? root.foreground : root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.iconLarge
          }

          MouseArea {
            id: slotMouse
            anchors.fill: parent
            hoverEnabled: true
            cursorShape: Qt.PointingHandCursor
            onClicked: root.openIconMenu()
          }
        }
      }

      PanelActionButton {
        id: timeButton
        anchors.verticalCenter: parent.verticalCenter
        iconText: "\u{F0150}"
        tooltipText: strings.t("time")
        foreground: root.newTime ? Commons.Color.accent : root.dimmed
        hoverColor: foreground
        fontFamily: root.fontFamily
        onClicked: root.openTimeMenu()
      }

      PanelActionButton {
        id: remindButton
        anchors.verticalCenter: parent.verticalCenter
        // A reminder counts from the time, so it waits for one.
        enabled: root.newTime !== ""
        opacity: enabled ? 1 : 0.4
        iconText: "\u{F009C}"
        tooltipText: strings.t("reminder")
        foreground: root.newReminders.length > 0 ? Commons.Color.accent : root.dimmed
        hoverColor: foreground
        fontFamily: root.fontFamily
        onClicked: {
          root.closeMenus()
          remindMenu.anchorPoint = remindButton.mapToItem(root, 0, remindButton.height)
          remindMenu.visible = true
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
        id: importantButton
        objectName: "importantButton"
        anchors.verticalCenter: parent.verticalCenter
        iconText: root.newImportant ? "\u{F04CE}" : "\u{F04D2}"
        tooltipText: strings.t("important")
        foreground: root.newImportant ? Commons.Color.accent : root.dimmed
        hoverColor: foreground
        fontFamily: root.fontFamily
        onClicked: root.toggleImportant()
      }

      PanelActionButton {
        id: listButton
        anchors.verticalCenter: parent.verticalCenter
        iconText: "\u{F0279}"
        tooltipText: strings.t("list")
        foreground: root.listById(root.newListId) ? root.listColor(root.newListId) : root.dimmed
        hoverColor: foreground
        fontFamily: root.fontFamily
        onClicked: {
          root.closeMenus()
          listMenu.anchorPoint = listButton.mapToItem(root, listButton.width, listButton.height)
          listMenu.visible = true
        }
      }
    }

    // What the next (or edited) task has, so the choices are visible while typing.
    Text {
      visible: root.newTime !== "" || root.newRepeat !== ""
      width: parent.width
      textFormat: Text.PlainText
      text: [
        root.newTime !== "" ? "\u{F0150}  " + root.newTime : "",
        root.newReminders.length > 0 ? "\u{F009C}  " + root.remindersSummary() : "",
        root.newRepeat !== "" ? "\u{F0456}  " + root.repeatSummary() : ""
      ].filter(function(part) { return part !== "" }).join("    ")
      elide: Text.ElideRight
      color: Commons.Color.accent
      font.family: root.fontFamily
      font.pixelSize: Style.font.bodySmall
    }

    Text {
      visible: root.editTask !== null
      width: parent.width
      textFormat: Text.PlainText
      text: strings.t("editHint")
      elide: Text.ElideRight
      color: root.dimmed
      font.family: root.fontFamily
      font.pixelSize: Style.font.caption
    }

    Item {
      width: parent.width
      height: parent.height - y

    // A day with nothing at all: the mark, faint, instead of a blank column.
    Column {
      objectName: "emptyDay"
      visible: root.tasks.overdue.length === 0 && root.tasks.open.length === 0 && root.completedRows.length === 0
        && !(listHeaderLoader.item && listHeaderLoader.item.visible)
      anchors.centerIn: parent
      spacing: Style.space(10)

      SuzuMark {
        anchors.horizontalCenter: parent.horizontalCenter
        size: Style.space(96)
        color: root.foreground
        opacity: 0.07
      }

      Text {
        anchors.horizontalCenter: parent.horizontalCenter
        textFormat: Text.PlainText
        text: strings.t(root.isToday ? "nothingToday" : "nothingThisDay")
        color: root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption
      }
    }

    Flickable {
      id: listScroll
      // Wider than the column by a few pixels each side, the content kept in
      // place by the margins: the clip would otherwise cut the list color bar
      // and the hover fill, which reach just past a row.
      readonly property real bleed: Style.space(6)
      x: -bleed
      width: parent.width + bleed * 2
      height: parent.height
      leftMargin: bleed
      rightMargin: bleed
      contentWidth: width - bleed * 2
      contentHeight: listColumn.implicitHeight
      clip: true
      boundsBehavior: Flickable.StopAtBounds

      Column {
        id: listColumn
        width: listScroll.width - listScroll.bleed * 2
        spacing: Style.space(2)
        // The rows are kept by task id (ScriptModel), so the ones that stay
        // slide to their new place.
        move: Transition {
          enabled: root.settling
          NumberAnimation { properties: "y"; duration: Style.duration(220); easing.type: Easing.BezierSpline; easing.bezierCurve: Style.easeOut }
        }

        Loader {
          id: listHeaderLoader
          width: parent.width
          sourceComponent: root.listHeader
        }

        SectionLabel {
          visible: root.tasks.overdue.length > 0
          topPadding: Style.space(6)
          bottomPadding: Style.space(4)
          text: strings.t("overdue").toUpperCase()
          color: Commons.Color.urgent
        }

        Repeater {
          model: ScriptModel { values: root.tasks.overdue; objectProp: "id" }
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
          model: ScriptModel { values: root.tasks.open; objectProp: "id" }
          TaskRow {}
        }

        Item {
          objectName: "completedHeader"
          visible: root.completedRows.length > 0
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

          RollingText {
            rolls: root.settling
            anchors.right: parent.right
            anchors.bottom: parent.bottom
            anchors.bottomMargin: Style.space(4)
            text: Lang.formatNumber(root.completedRows.length)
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
          model: ScriptModel { values: root.showCompleted ? root.completedRows : []; objectProp: "id" }
          TaskRow {}
        }
      }
    }
    }
  }

  // Esc, a click outside it, or Cancel (picked by default, so Enter cancels too)
  // leave the task alone. Over the whole panel like the list one: in the
  // dialog host, centered, the rest darkened behind it.
  ConfirmDialog {
    id: deleteConfirm
    objectName: "deleteConfirm"
    parent: root.dialogHost || root
    anchors.fill: parent
    z: 70
    opened: root.deleteTask !== null
    scrim: root.dialogScrim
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

  // When a late task was done, in the same place and dim as the delete
  // confirmation. Esc or a click outside leaves the task open.
  DoneDateDialog {
    id: doneDateDialog
    objectName: "doneDateDialog"
    parent: root.dialogHost || root
    anchors.fill: parent
    z: 70
    opened: root.lateTask !== null
    scrim: root.dialogScrim
    foreground: root.foreground
    fontFamily: root.fontFamily
    message: root.lateTask ? strings.t("doneWhen").arg(root.lateTask.title) + "\n"
      + strings.t("doneWasDue").arg(root.dateOf(root.lateTask.day).toLocaleDateString(root.labelLocale, "MMM d")) : ""
    dueText: root.lateTask ? strings.t("doneOnDue").arg(root.dateOf(root.lateTask.day).toLocaleDateString(root.labelLocale, "MMM d")) : ""
    todayText: strings.t("doneToday")
    cancelText: strings.t("cancel")
    onOpenedChanged: {
      selectedIndex = 0
      if (opened) forceActiveFocus()
      else root.leaveRequested()
    }
    Keys.onPressed: function(event) {
      handleKey(event)
      event.accepted = true
    }
    onPickedDue: root.finishLate(true)
    onPickedToday: root.finishLate(false)
    onCanceled: root.lateTask = null
  }

  // Clicking anywhere else closes the menus.
  MouseArea {
    anchors.fill: parent
    visible: menu.visible || repeatMenu.visible || timeMenu.visible || remindMenu.visible || listMenu.visible || iconMenu.visible
    z: 9
    acceptedButtons: Qt.AllButtons
    onPressed: root.closeMenus()
  }

  IconPicker {
    id: iconMenu
    objectName: "iconMenu"
    property point anchorPoint: Qt.point(0, 0)
    visible: false
    z: 10
    x: Math.max(0, Math.min(anchorPoint.x, root.width - width))
    y: Math.max(0, Math.min(anchorPoint.y, root.height - height))
    selected: root.newIcon
    foreground: root.foreground
    fontFamily: root.fontFamily
    onPicked: key => root.pickIcon(key)
  }

  Rectangle {
    id: listMenu
    objectName: "listMenu"
    property point anchorPoint: Qt.point(0, 0)
    visible: false
    z: 10
    // Opens leftward from the button, at the column's right edge.
    x: Math.max(0, Math.min(anchorPoint.x - width, root.width - width))
    y: Math.max(0, Math.min(anchorPoint.y, root.height - height))
    width: Style.space(180)
    height: listMenuColumn.implicitHeight + Style.space(8)
    radius: Style.cornerRadius
    color: Commons.Color.popups.background
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

    Column {
      id: listMenuColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)

      PopupMenuRow {
        text: strings.t("noList")
        checked: root.newListId === null
        onTriggered: root.pickList(null)
      }

      Repeater {
        model: root.lists

        Item {
          id: listRow
          required property var modelData
          width: parent.width
          height: Style.spacing.popupRowHeight

          PopupMenuRow {
            anchors.fill: parent
            // Room for the color dot before the name.
            text: "     " + listRow.modelData.name
            checked: root.newListId === listRow.modelData.id
            onTriggered: root.pickList(listRow.modelData.id)
          }

          Rectangle {
            x: Style.spacing.controlPaddingX
            anchors.verticalCenter: parent.verticalCenter
            width: Style.space(8)
            height: width
            radius: width / 2
            color: root.listColor(listRow.modelData.id)
          }
        }
      }

      Rectangle {
        width: parent.width
        height: Style.space(9)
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
        text: "+  " + strings.t("newList")
        onTriggered: root.requestNewList()
      }
    }
  }

  Rectangle {
    id: timeMenu
    objectName: "timeMenu"
    property point anchorPoint: Qt.point(0, 0)
    visible: false
    z: 10
    x: Math.max(0, Math.min(anchorPoint.x, root.width - width))
    y: Math.max(0, Math.min(anchorPoint.y, root.height - height))
    width: Style.space(130)
    height: timeColumn.implicitHeight + Style.space(8)
    radius: Style.cornerRadius
    color: Commons.Color.popups.background
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

    Column {
      id: timeColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)
      spacing: Style.space(4)

      // 24-hour HH:MM: the mask fills in the colon as digits are typed.
      TextField {
        id: timeInput
        objectName: "timeInput"
        width: parent.width
        inputMask: "00:00"
        placeholderText: strings.t("timeHint")
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.applyTimeInput()
        Keys.onEscapePressed: function(event) {
          root.closeMenus()
          event.accepted = true
        }
      }

      PopupMenuRow {
        visible: root.newTime !== ""
        text: strings.t("none")
        onTriggered: root.clearTime()
      }
    }
  }

  Rectangle {
    id: remindMenu
    objectName: "remindMenu"
    property point anchorPoint: Qt.point(0, 0)
    visible: false
    z: 10
    x: Math.max(0, Math.min(anchorPoint.x, root.width - width))
    y: Math.max(0, Math.min(anchorPoint.y, root.height - height))
    width: Style.space(170)
    height: remindColumn.implicitHeight + Style.space(8)
    radius: Style.cornerRadius
    color: Commons.Color.popups.background
    border.width: Style.spacing.hairline
    border.color: Style.normalBorderFor(root.foreground, Commons.Color.accent)

    Column {
      id: remindColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)

      PopupMenuRow {
        text: strings.t("none")
        checked: root.newReminders.length === 0
        onTriggered: root.clearReminders()
      }

      Repeater {
        model: TaskStore.REMIND_OFFSETS

        PopupMenuRow {
          required property int modelData
          readonly property bool picked: root.newReminders.indexOf(modelData) !== -1
          text: root.remindLabel(modelData)
          checked: picked
          // At the limit only a picked one can be clicked, to remove it.
          enabled: picked || root.newReminders.length < TaskStore.MAX_REMINDERS
          opacity: enabled ? 1 : 0.4
          onTriggered: root.toggleRemind(modelData)
        }
      }
    }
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

    Column {
      id: menuColumn
      anchors.fill: parent
      anchors.margins: Style.space(4)

      // Won't do or Reopen, and Delete; editing is a click on the task and
      // the star is on the field.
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
