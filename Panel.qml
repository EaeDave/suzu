import QtQuick
import Quickshell
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "Model.js" as Model
import "tasks"
import "tasks/TaskStore.js" as TaskStore
import "lists"
import "lists/ListStore.js" as ListStore
import "sync/SyncClient.js" as SyncClient
import "settings"
import "habits"
import "holidays"
import "holidays/Holidays.js" as Holidays
import "holidays/HolidayStore.js" as HolidayStore
import "i18n"
import "brand"

// The clock's calendar popup: a month grid with ISO week numbers, built to
// sit beside the weather panel — same hero-over-detail composition, same
// spacing scale, same small-caps labels.
//
// Suzu turns the grid into a picker: clicking a day shows its tasks in the
// column on the right, and dots under a day count its open tasks (red when
// they are overdue). Chevrons, the scroll wheel, and the arrow keys still
// step the month.
//
// BarWidget.qml owns the bar label and hands this panel the button to
// anchor against.
Panel {
  id: root
  moduleName: "omarchy.clock"
  ipcTarget: "omarchy.clock"
  manageIpc: false

  property var anchorItem: null

  // The bar tracks the widget mounted in its slot — BarWidget.qml — not this
  // nested panel. Everything the bar identifies a panel by has to be that
  // widget: the popout coordinator (and with it the open-panel dot under the
  // pill) compares against `slot.activeItem`, and switchPanelFrom looks the
  // slot up the same way.
  property var hostWidget: null
  readonly property var barIdentity: hostWidget || root

  // ---- Today. The wall clock keeps this honest across midnight so the
  //      highlight rolls over without the panel being reopened.
  property date today: new Date()
  readonly property string todayKey: Model.keyForDate(today)

  // The month on screen, and how many weeks past its six show above and below
  // while the grid rolls to it. One value, so a step is one change: with the
  // year and the month apart, January would pass through another year's.
  property var view: ({ year: today.getFullYear(), month: today.getMonth(), above: 0, below: 0 })
  // The day whose tasks the column shows. Opening the panel goes back to today.
  property string selectedKey: todayKey

  // Opened once with the panel; every change bumps the revision so the task
  // column and the dots reload together.
  readonly property var taskDb: TaskStore.open()
  property int taskRevision: 0
  // One dim behind every confirmation (delete a task, delete a list), dark
  // enough that only the dialog reads.
  readonly property color dialogScrim: Qt.rgba(Commons.Color.background.r, Commons.Color.background.g, Commons.Color.background.b, 0.8)
  // The list filter (null for every task, or a list id) and whether the rail
  // is open, both kept across restarts (loaded on open).
  property var listFilter: null
  property bool railExpanded: false
  // The settings page, over the calendar and tasks while open, and the
  // settings it shows (saved in prefs; volumes 0 to 100).
  property bool settingsOpen: false
  property bool soundOn: true
  property int soundVolume: 100
  property bool remindersOn: true
  property int reminderVolume: 100
  // Syncing with a Suzu server (sync/): off, or on with its address and token.
  property bool syncOn: false
  property string syncUrl: ""
  property string syncToken: ""
  // The bar's Sync agent, for its status line in the settings.
  readonly property var syncAgent: root.hostWidget && root.hostWidget.sync ? root.hostWidget.sync : null
  // The Habits page, over the calendar and tasks like the settings, and
  // whether the column folds the day's habits into one line (kept in prefs).
  property bool habitsOpen: false
  property bool habitsCollapsed: false
  readonly property var taskLists: {
    root.taskRevision
    return ListStore.lists(taskDb)
  }
  readonly property var taskMarks: {
    root.taskRevision
    return TaskStore.monthMarks(taskDb, weeks[0].days[0].key, weeks[weeks.length - 1].days[6].key, todayKey, listFilter)
  }

  ListColors { id: listColors }

  // Holidays: br.json's rules for the state and city chosen here, the
  // commemorative dates unless turned off, and the owner's own (synced, so a
  // sync's reload brings them in).
  HolidayData { id: holidayFile }
  readonly property var holidayOptions: {
    root.taskRevision
    return HolidayStore.options(taskDb)
  }
  // "holiday", "ring" or nothing per day key on screen.
  readonly property var holidayMarks: {
    var out = {}
    if (!holidayFile.data && root.holidayOptions.custom.length === 0) return out
    for (var w = 0; w < weeks.length; w++)
      for (var d = 0; d < 7; d++) {
        var key = weeks[w].days[d].key
        out[key] = Holidays.markOf(Holidays.entriesOn(holidayFile.data, key, root.holidayOptions))
      }
    return out
  }

  // A list's color by id; a task in no list takes the accent.
  function listColorFor(listId) {
    for (var i = 0; i < root.taskLists.length; i++)
      if (root.taskLists[i].id === listId) return listColors.color(root.taskLists[i].color)
    return Commons.Color.accent
  }

  // A saved filter whose list is gone falls back to every task.
  function loadListPrefs() {
    var saved = ListStore.pref(root.taskDb, "lists.filter", null)
    root.listFilter = root.taskLists.some(function(l) { return l.id === saved }) ? saved : null
    root.railExpanded = ListStore.pref(root.taskDb, "lists.expanded", false) === true
    root.soundOn = ListStore.pref(root.taskDb, "sound.on", true) !== false
    root.soundVolume = ListStore.pref(root.taskDb, "sound.volume", 100)
    root.remindersOn = ListStore.pref(root.taskDb, "reminders.on", true) !== false
    root.reminderVolume = ListStore.pref(root.taskDb, "reminders.volume", 100)
    Lang.choice = ListStore.pref(root.taskDb, "language", "")
    var sync = SyncClient.settings(root.taskDb)
    root.syncOn = sync.on
    root.syncUrl = sync.url
    root.syncToken = sync.token
    root.habitsCollapsed = ListStore.pref(root.taskDb, "habits.collapsed", false) === true
  }

  function setHabitsCollapsed(collapsed) {
    root.habitsCollapsed = collapsed
    ListStore.setPref(root.taskDb, "habits.collapsed", collapsed)
  }

  // A change on the settings page: shown at once, saved for next time.
  function setSetting(key, value) {
    if (key === "sound.on") root.soundOn = value
    else if (key === "sound.volume") root.soundVolume = value
    else if (key === "reminders.on") root.remindersOn = value
    else if (key === "reminders.volume") root.reminderVolume = value
    else if (key === "language") Lang.choice = value
    else if (key === "holidays.uf" || key === "holidays.city" || key === "holidays.commemorative") {
      ListStore.setPref(root.taskDb, key, value)
      // Another state's towns are not this one's.
      if (key === "holidays.uf") ListStore.setPref(root.taskDb, "holidays.city", "")
      root.taskRevision++
      return
    }
    else return
    ListStore.setPref(root.taskDb, key, value)
    // What came due while they were off never rang: none of it waits to be seen.
    if (key === "reminders.on" && value) TaskStore.see(root.taskDb)
  }

  function addHoliday(day, name, yearly) {
    HolidayStore.add(root.taskDb, day, name, yearly)
    root.taskRevision++
  }

  function removeHoliday(id) {
    HolidayStore.remove(root.taskDb, id)
    root.taskRevision++
  }

  function pickListFilter(filter) {
    root.listFilter = filter
    ListStore.setPref(root.taskDb, "lists.filter", filter)
  }

  // A wheel notch steps one month, and a touchpad adds up its smaller deltas
  // until they make a notch's worth.
  property real wheelAccumulator: 0

  // Local noon, so a first of the month with no midnight (Havana, April 2012)
  // still names its own month; UTC would name the previous one west of Greenwich.
  readonly property date viewDate: new Date(view.year, view.month, 1, 12)
  readonly property bool viewingCurrentMonth: view.year === today.getFullYear() && view.month === today.getMonth()

  // Pinned to today, not to the month being browsed — stepping through the
  // calendar does not change how much of the year is gone.
  readonly property real yearDone: Model.yearProgress(today.getFullYear(), today.getMonth(), today.getDate())
  readonly property int yearDonePercent: Model.yearProgressPercent(today.getFullYear(), today.getMonth(), today.getDate())

  // Memento mori, for anyone who goes looking: double-tapping the year bar
  // asks for a birth year and a life expectancy, and a second bar tracks one
  // against the other. A birth year rather than an age, so it keeps counting
  // on its own. Without one the bar stays hidden.
  readonly property int birthYear: Model.parseBirthYear(setting("birthYear", 0), today.getFullYear())
  readonly property int age: Model.ageFromBirthYear(birthYear, today.getFullYear())
  readonly property int lifeExpectancy: Model.parseLifeExpectancy(setting("lifeExpectancy", 0))
  readonly property real lifeDone: Model.lifeProgress(age, lifeExpectancy)
  readonly property int lifeDonePercent: Model.lifeProgressPercent(age, lifeExpectancy)
  property bool editingLife: false

  // Unset falls through to the locale's own first day, so a fresh install
  // starts out matching the rest of the desktop rather than a hardcoded
  // convention. Clicking the grid's "W" heading writes the choice back to
  // shell.json.
  readonly property int weekStart: Model.normalizedWeekStart(setting("weekStartDay", null), labelLocale.firstDayOfWeek)
  // Names and the default week start follow the Omarchy language rather than
  // the system locale, which only catches up at the next login.
  readonly property var labelLocale: Qt.locale(Lang.formatLocale)
  // Qt's MMMM is the genitive form ("октября"), right beside a day but not
  // in a month heading, so the title takes the standalone name ("октябрь")
  // and lets each language order it against the year.
  readonly property string monthYearLabel: Lang.shell("clock.monthYear")
    .arg(labelLocale.standaloneMonthName(viewDate.getMonth(), Locale.LongFormat))
    .arg(viewDate.toLocaleDateString(labelLocale, "yyyy"))
  readonly property string nextWeekStartLabel: labelLocale.dayName(Model.toggledWeekStart(weekStart), Locale.LongFormat)
  readonly property var weekdays: Model.weekdayOrder(weekStart)
  readonly property var weeks: Model.monthGrid(view.year, view.month, weekStart, todayKey, view.above, view.below)

  // The weeks are one tape the view moves along. A month away, it rolls there
  // from wherever it is, so the week two months share stays the same row;
  // farther it jumps. `tapeAt` is the week at the top, set below and never
  // bound: a binding would be at the new month before the roll starts.
  readonly property int viewWeek: Model.weekIndex(view.year, view.month, weekStart)
  property real tapeAt
  property bool rolling: false
  property int rollDirection: 1
  onViewWeekChanged: if (!root.rolling) root.tapeAt = root.viewWeek

  function showMonth(year, month) {
    var step = (year - root.view.year) * 12 + month - root.view.month
    if (step === 0) return
    var to = Model.weekIndex(year, month, root.weekStart)
    roll.stop()
    // Before the month changes, for what rolls or fades with it.
    root.rolling = Math.abs(step) === 1 && root.opened && Style.duration(1) > 0
    root.rollDirection = step > 0 ? 1 : -1
    root.view = {
      year: year,
      month: month,
      above: root.rolling ? Math.max(0, Math.ceil(to - root.tapeAt)) : 0,
      below: root.rolling ? Math.max(0, Math.ceil(root.tapeAt - to)) : 0
    }
    if (root.rolling) roll.start()
  }

  NumberAnimation {
    id: roll
    target: root
    property: "tapeAt"
    to: root.viewWeek
    duration: Style.duration(240)
    easing.type: Easing.OutCubic
    onFinished: {
      root.rolling = false
      root.tapeAt = root.viewWeek
      root.view = { year: root.view.year, month: root.view.month, above: 0, below: 0 }
    }
  }

  // How much of today is done: what the bell beside the date holds.
  readonly property real dayLevel: {
    root.taskRevision
    var today = TaskStore.todayProgress(taskDb, todayKey)
    return today.total > 0 ? today.done / today.total : 0
  }

  // Guarded so the widget renders before the bar is injected (the bar-widget
  // contract instantiates it bare).
  readonly property color contentForeground: bar ? bar.foreground : Commons.Color.foreground
  readonly property string contentFontFamily: bar ? bar.fontFamily : Style.font.family

  // Larger than the built-in clock's 52x34: Suzu is opened to work in, not
  // just to glance at.
  readonly property int cellWidth: Style.space(60)
  readonly property int cellHeight: Style.space(40)
  readonly property int cellSpacing: Style.space(2)
  readonly property int weekColumnWidth: Style.space(32)
  readonly property int gutterWidth: Style.space(14)
  // The calendar keeps the width the built-in clock panel had; the tasks sit
  // to its right, past a hairline.
  readonly property int calendarWidth: Style.space(620)
  readonly property int paneGap: Style.space(28)
  readonly property int taskWidth: Style.space(420)
  // The lists rail on the left, collapsed or open, and the gap after it.
  readonly property int railWidth: root.railExpanded ? Style.space(170) : Style.space(40)
  readonly property int railGap: Style.space(16)

  function open() {
    refresh()
    root.controller.show()
  }

  function close() {
    // Dismissing the panel mid-edit would otherwise leave the inputs up,
    // waiting behind a closed popup for the next time it opens.
    if (root.editingLife) root.cancelEditingLife()
    root.controller.hide()
  }

  function toggle() {
    if (root.opened) root.close()
    else root.open()
  }

  function switchPanel(direction) {
    if (root.bar && typeof root.bar.switchPanelFrom === "function")
      return root.bar.switchPanelFrom(root.barIdentity, direction)
    return false
  }

  function refresh() {
    root.today = new Date()
    root.goToToday()
    root.taskRevision++
    root.loadListPrefs()
    root.settingsOpen = false
    root.habitsOpen = false
    root.reopened()
    if (root.syncAgent) root.syncAgent.syncNow(true)
  }

  function setSyncOn(on) {
    SyncClient.setOn(root.taskDb, on)
    root.syncOn = on
    if (on && root.syncAgent) root.syncAgent.syncNow(true)
  }

  function connectSync(url, token) {
    SyncClient.connect(root.taskDb, url, token)
    var sync = SyncClient.settings(root.taskDb)
    root.syncOn = sync.on
    root.syncUrl = sync.url
    root.syncToken = sync.token
    if (root.syncAgent) root.syncAgent.syncNow(true)
  }

  // The panel reopened; the list rail (inside content, out of reach here)
  // drops a menu or a name left open.
  signal reopened()

  // A change from outside (a habit notice's button): reload what is shown.
  function reload() {
    root.taskRevision++
  }

  // The same catch-up for the calendar's own clock, which is how today moves
  // after a sleep that crossed midnight. Its onDateChanged keeps a browsed
  // month, where refresh() would send it back to today.
  function resync() {
    clock.resync()
  }

  function goToToday() {
    root.showMonth(today.getFullYear(), today.getMonth())
    root.selectedKey = root.todayKey
  }

  function selectDay(day) {
    root.selectedKey = day.key
    root.showMonth(day.year, day.month)
  }

  function moveMonth(delta) {
    var next = Model.stepMonth(view.year, view.month, delta)
    root.showMonth(next.year, next.month)
  }

  function moveYear(delta) {
    moveMonth(delta * 12)
  }

  // Applied locally first so the panel redraws on the click itself; the
  // shell.json write comes back through the bar as the same value. With no
  // writable entry (the widget is not in the layout) it stays a session-only
  // preference rather than doing nothing. The host widget builds its own
  // entry when the label format is cycled, so it has to be kept in step or
  // it would write this key straight back out from a stale copy.
  function persistSettings(values) {
    var entry = { id: root.moduleName }
    for (var existing in root.settings) if (existing !== "id") entry[existing] = root.settings[existing]
    for (var key in values) entry[key] = values[key]

    root.settings = entry
    if (root.hostWidget && "settings" in root.hostWidget) root.hostWidget.settings = entry
    if (root.bar && root.bar.shell && typeof root.bar.shell.updateEntryInline === "function")
      root.bar.shell.updateEntryInline(root.moduleName, entry)
  }

  function setWeekStart(day) {
    var next = Model.normalizedWeekStart(day, root.weekStart)
    if (next === root.weekStart) return
    persistSettings({ weekStartDay: Model.weekStartSettingName(next) })
  }

  function startEditingLife() {
    root.editingLife = true
    Qt.callLater(function() {
      var content = panel.loadedContent
      if (!content) return
      var bornField = content.bornField
      var expectancyField = content.expectancyField
      bornField.text = root.birthYear > 0 ? String(root.birthYear) : ""
      expectancyField.text = String(root.lifeExpectancy)
      bornField.selectAll()
      bornField.forceActiveFocus()
    })
  }

  function cancelEditingLife() {
    root.editingLife = false
    Qt.callLater(function() { if (panel.loadedContent) panel.loadedContent.forceActiveFocus() })
  }

  // Shared by both fields: Tab hops to the other one, Enter commits the pair,
  // Escape drops the lot.
  function handleLifeKey(event, other) {
    if (event.key === Qt.Key_Escape) {
      root.cancelEditingLife()
      event.accepted = true
    } else if (event.key === Qt.Key_Return || event.key === Qt.Key_Enter) {
      root.commitLife()
      event.accepted = true
    } else if (event.key === Qt.Key_Tab || event.key === Qt.Key_Backtab) {
      other.selectAll()
      other.forceActiveFocus()
      event.accepted = true
    }
  }

  // Double-tapping the life bar puts it away again. The expectancy stays in
  // the config so setting a birth year again brings your own number back
  // rather than the default.
  function clearLife() {
    if (root.birthYear <= 0) return
    persistSettings({ birthYear: 0 })
  }

  function commitLife() {
    var content = panel.loadedContent
    if (!content) return
    var bornField = content.bornField
    var expectancyField = content.expectancyField
    var born = Model.parseBirthYear(bornField.text, today.getFullYear())
    var span = Model.parseLifeExpectancy(expectancyField.text)
    if (born !== root.birthYear || span !== root.lifeExpectancy)
      persistSettings({ birthYear: born, lifeExpectancy: span })
    cancelEditingLife()
  }

  function toggleWeekStart() {
    setWeekStart(Model.toggledWeekStart(root.weekStart))
  }

  // English short day names, matching the rest of the interface.
  function weekdayLabel(weekday) {
    return String(labelLocale.dayName(weekday, Locale.ShortFormat)).toUpperCase()
  }

  WallClock {
    id: clock
    onDateChanged: {
      if (Model.keyForDate(clock.date) === String(root.todayKey)) return
      var followToday = root.viewingCurrentMonth
      // A day other than today stays selected across midnight, so a task
      // being typed does not land on the new today.
      var keepSelection = root.selectedKey !== root.todayKey ? root.selectedKey : ""
      root.today = clock.date
      if (followToday) root.goToToday()
      if (keepSelection) root.selectedKey = keepSelection
    }
  }

  KeyboardPanel {
    id: panel
    anchorItem: root.anchorItem
    owner: root.barIdentity
    bar: root.bar
    open: root.opened
    // Anchor under the widget rather than the middle of the bar, so the
    // popup follows wherever the widget is placed.
    centerOnBar: false
    focusTarget: panel.loadedContent
    contentWidth: panel.fittedContentWidth(root.railWidth + root.railGap + root.calendarWidth + root.paneGap * 2 + root.taskWidth)
    contentHeight: panel.fittedContentHeight(panel.loadedContentHeight)

    content: PanelKeyCatcher {
      id: keyCatcher
      property alias bornField: bornField
      property alias expectancyField: expectancyField
      implicitHeight: calendarColumn.implicitHeight
      anchors.fill: parent
      clip: true
      blocked: root.editingLife || taskColumn.editing || listRail.editing || root.settingsOpen || root.habitsOpen
      onMoveRequested: function(dx, dy) {
        if (dx !== 0) root.moveMonth(dx)
        if (dy !== 0) root.moveYear(dy)
      }
      onActivateRequested: root.goToToday()
      onCloseRequested: root.close()
      onTabRequested: function(direction) { root.switchPanel(direction) }
      onTextKey: function(t) {
        if (t === "[") root.moveMonth(-1)
        else if (t === "]") root.moveMonth(1)
        else if (t === "{") root.moveYear(-1)
        else if (t === "}") root.moveYear(1)
        else if (t === "t" || t === "T") root.goToToday()
        else if (t === "w" || t === "W") root.toggleWeekStart()
      }

      // A click anywhere outside the task being edited saves it and ends the
      // edit; the click itself still reaches what is under it. Closing the
      // panel saves it too.
      MouseArea {
        anchors.fill: parent
        z: 100
        acceptedButtons: Qt.LeftButton
        onPressed: function(mouse) {
          var point = mapToItem(taskColumn, mouse.x, mouse.y)
          taskColumn.pressedAt(point.x, point.y)
          mouse.accepted = false
        }
      }

      Connections {
        target: root
        function onOpenedChanged() {
          if (!root.opened) taskColumn.commitEdit()
        }
        function onReopened() {
          listRail.reset()
        }
      }

      // The gear slides the page aside, fading, and the settings in from the
      // right; going back runs it in reverse.
      SettingsPage {
        id: settingsPage
        objectName: "settingsPage"
        width: parent.width
        height: parent.height
        x: root.settingsOpen ? 0 : width
        opacity: root.settingsOpen ? 1 : 0
        visible: opacity > 0
        z: 1
        soundOn: root.soundOn
        soundVolume: root.soundVolume
        remindersOn: root.remindersOn
        reminderVolume: root.reminderVolume
        syncOn: root.syncOn
        syncUrl: root.syncUrl
        syncToken: root.syncToken
        syncStatus: root.syncAgent ? root.syncAgent.status : "off"
        syncLastAt: root.syncAgent ? root.syncAgent.lastAt : ""
        syncError: root.syncAgent ? root.syncAgent.error : ""
        holidayData: holidayFile.data
        holidayOptions: root.holidayOptions
        onHolidayAdded: function(day, name, yearly) { root.addHoliday(day, name, yearly) }
        onHolidayRemoved: function(id) { root.removeHoliday(id) }
        foreground: root.contentForeground
        fontFamily: root.contentFontFamily
        onChanged: function(key, value) { key === "sync.on" ? root.setSyncOn(value) : root.setSetting(key, value) }
        onSyncConnect: function(url, token) { root.connectSync(url, token) }
        onBackRequested: root.settingsOpen = false
        Behavior on x { NumberAnimation { duration: Style.duration(260); easing.type: Easing.BezierSpline; easing.bezierCurve: Style.easeOut } }
        Behavior on opacity { NumberAnimation { duration: Style.duration(200) } }
      }

      Connections {
        target: root
        function onSettingsOpenChanged() {
          if (root.settingsOpen) {
            taskColumn.commitEdit()
            settingsPage.cursor = 0
            settingsPage.forceActiveFocus()
          } else {
            keyCatcher.forceActiveFocus()
          }
        }
        function onHabitsOpenChanged() {
          if (root.habitsOpen) {
            taskColumn.commitEdit()
            if (habitsPage.formHabit === null) habitsPage.forceActiveFocus()
          } else {
            habitsPage.reset()
            keyCatcher.forceActiveFocus()
          }
        }
      }

      // The habits slide in like the settings.
      HabitsPage {
        id: habitsPage
        objectName: "habitsPage"
        width: parent.width
        height: parent.height
        x: root.habitsOpen ? 0 : width
        opacity: root.habitsOpen ? 1 : 0
        visible: opacity > 0 || root.habitsOpen
        z: 1
        db: root.taskDb
        revision: root.taskRevision
        todayKey: root.todayKey
        labelLocale: root.labelLocale
        weekStart: root.weekStart
        foreground: root.contentForeground
        fontFamily: root.contentFontFamily
        dialogHost: keyCatcher
        dialogScrim: root.dialogScrim
        onEdited: root.taskRevision++
        onBackRequested: root.habitsOpen = false
        Behavior on x { NumberAnimation { duration: Style.duration(260); easing.type: Easing.BezierSpline; easing.bezierCurve: Style.easeOut } }
        Behavior on opacity { NumberAnimation { duration: Style.duration(200) } }
      }

      Flickable {
        id: calendarScroll
        width: parent.width
        height: parent.height
        x: root.settingsOpen || root.habitsOpen ? -width * 0.3 : 0
        opacity: root.settingsOpen || root.habitsOpen ? 0 : 1
        visible: opacity > 0
        Behavior on x { NumberAnimation { duration: Style.duration(260); easing.type: Easing.BezierSpline; easing.bezierCurve: Style.easeOut } }
        Behavior on opacity { NumberAnimation { duration: Style.duration(200) } }
        contentWidth: panesRow.width
        contentHeight: calendarColumn.implicitHeight
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        interactive: contentHeight > height || contentWidth > width

        Row {
          id: panesRow

          // Above the calendar, so its menu and hover names can spill over it.
          ListRail {
            id: listRail
            z: 2
            height: calendarColumn.implicitHeight
            db: root.taskDb
            colors: listColors
            filter: root.listFilter
            expanded: root.railExpanded
            revision: root.taskRevision
            foreground: root.contentForeground
            fontFamily: root.contentFontFamily
            dialogHost: keyCatcher
            dialogScrim: root.dialogScrim
            onExpandRequested: function(expanded) {
              root.railExpanded = expanded
              ListStore.setPref(root.taskDb, "lists.expanded", expanded)
            }
            onFilterPicked: function(filter) { root.pickListFilter(filter) }
            onEdited: root.taskRevision++
            onLeaveRequested: keyCatcher.forceActiveFocus()
            onSettingsRequested: root.settingsOpen = true
            onHabitsRequested: {
              habitsPage.reset()
              root.habitsOpen = true
            }
          }

          Item {
            width: root.railGap
            height: 1
          }

          Column {
            id: calendarColumn
            // Never narrower than the grid. The popup width is capped to what
            // the screen allows, and a fixed seven-column grid would otherwise
            // lose its last days off the edge instead of scrolling. The tasks
            // get taskWidth when the screen allows it and shrink on a narrow one.
            width: Math.max(calendarScroll.width - root.railWidth - root.railGap - root.paneGap * 2 - root.taskWidth, gridColumn.width)
            spacing: Style.space(8)

            // ---- Hero: today, centered. Once the view has stepped back
            //      it is also the way home — clicking the date you are
            //      looking for beats hunting for a reset button.
            Item {
              width: parent.width
              height: heroRow.height

              Row {
                id: heroRow
                anchors.horizontalCenter: parent.horizontalCenter
                spacing: Style.space(22)

                // Suzu's mark where the clock had a calendar icon. Its box
                // spans the date's cap height plus a little, bottom on the
                // baseline, so it neither towers over the digits nor sits low.
                // It fills as today's tasks are done and rings at the last.
                Bell {
                  id: heroBell
                  objectName: "heroMark"
                  size: 34
                  y: heroDate.y + heroDate.baselineOffset - size + 2
                  color: heroMouse.containsMouse
                    ? Style.hoverStateColor(root.contentForeground, Commons.Color.accent)
                    : root.contentForeground
                  fillColor: Commons.Color.accent
                  echoColor: Commons.Color.accent
                  level: root.dayLevel
                  // Only while it is watched: opened, it already stands there.
                  Behavior on level {
                    enabled: root.opened
                    NumberAnimation { duration: Style.duration(280); easing.type: Easing.OutCubic }
                  }

                  // Once full.
                  Timer {
                    id: dayDone
                    interval: Style.duration(280)
                    onTriggered: heroBell.ring(27)
                  }
                }

                Text {
                  id: heroDate
                  textFormat: Text.PlainText
                  anchors.verticalCenter: parent.verticalCenter
                  text: root.today.toLocaleDateString(root.labelLocale, Lang.shell("clock.dayMonthFormat"))
                  color: heroMouse.containsMouse
                    ? Style.hoverStateColor(root.contentForeground, Commons.Color.accent)
                    : root.contentForeground
                  font.family: root.contentFontFamily
                  font.pixelSize: 42
                  font.bold: true
                }
              }

              MouseArea {
                id: heroMouse
                x: heroRow.x
                y: heroRow.y
                width: heroRow.width
                height: heroRow.height
                enabled: !root.viewingCurrentMonth
                hoverEnabled: enabled
                cursorShape: Qt.PointingHandCursor
                onClicked: root.goToToday()

                PanelToolTip {
                  visible: heroMouse.containsMouse
                  text: Lang.shell("clock.backToToday")
                  fontFamily: root.contentFontFamily
                }
              }
            }

            // ---- Year progress, doubling as the rule under the hero:
            //      a plain hairline said nothing, and whole days done
            //      over days in the year says the same thing louder.
            Item {
              width: parent.width
              height: yearBlock.y + yearBlock.height

              Item {
                id: yearBlock
                y: Style.space(6)
                anchors.horizontalCenter: parent.horizontalCenter
                width: gridColumn.width
                height: Math.max(yearLabel.implicitHeight, Style.space(10))

                TapHandler {
                  enabled: !root.editingLife
                  onDoubleTapped: root.startEditingLife()
                }

                Row {
                  visible: root.editingLife
                  anchors.horizontalCenter: parent.horizontalCenter
                  anchors.verticalCenter: parent.verticalCenter
                  spacing: Style.space(10)

                  Text {
                    anchors.verticalCenter: parent.verticalCenter
                    text: Lang.shell("clock.born")
                    textFormat: Text.PlainText
                    color: Qt.darker(root.contentForeground, 1.5)
                    font.family: root.contentFontFamily
                    font.pixelSize: Style.font.bodySmall
                    font.letterSpacing: 1
                  }

                  TextField {
                    id: bornField
                    width: Style.space(70)
                    anchors.verticalCenter: parent.verticalCenter
                    placeholderText: Lang.shell("clock.year")
                    foreground: root.contentForeground
                    font.family: root.contentFontFamily
                    inputMethodHints: Qt.ImhDigitsOnly

                    Keys.onPressed: function(event) { root.handleLifeKey(event, expectancyField) }
                  }

                  Text {
                    anchors.verticalCenter: parent.verticalCenter
                    anchors.verticalCenterOffset: 0
                    leftPadding: Style.space(6)
                    text: Lang.shell("clock.liveTo")
                    textFormat: Text.PlainText
                    color: Qt.darker(root.contentForeground, 1.5)
                    font.family: root.contentFontFamily
                    font.pixelSize: Style.font.bodySmall
                    font.letterSpacing: 1
                  }

                  TextField {
                    id: expectancyField
                    width: Style.space(60)
                    anchors.verticalCenter: parent.verticalCenter
                    placeholderText: "90"
                    foreground: root.contentForeground
                    font.family: root.contentFontFamily
                    inputMethodHints: Qt.ImhDigitsOnly

                    Keys.onPressed: function(event) { root.handleLifeKey(event, bornField) }
                  }
                }

                Text {
                  id: yearLabel
                  textFormat: Text.PlainText
                  visible: !root.editingLife
                  anchors.left: parent.left
                  anchors.verticalCenter: parent.verticalCenter
                  text: Lang.formatNumber(root.today.getFullYear())
                  color: Qt.darker(root.contentForeground, 1.5)
                  font.family: root.contentFontFamily
                  font.pixelSize: Style.font.bodySmall
                  font.letterSpacing: 1
                }

                Text {
                  id: yearPercent
                  textFormat: Text.PlainText
                  visible: !root.editingLife
                  anchors.right: parent.right
                  anchors.verticalCenter: parent.verticalCenter
                  text: Lang.formatNumber(root.yearDonePercent) + "%"
                  color: root.contentForeground
                  font.family: root.contentFontFamily
                  font.pixelSize: Style.font.bodySmall
                }

                Rectangle {
                  id: yearTrack
                  visible: !root.editingLife
                  anchors.left: yearLabel.right
                  anchors.right: yearPercent.left
                  anchors.leftMargin: Style.space(12)
                  anchors.rightMargin: Style.space(12)
                  anchors.verticalCenter: parent.verticalCenter
                  height: Style.space(6)
                  radius: Style.cornerRadius > 0 ? height / 2 : 0
                  color: Qt.rgba(root.contentForeground.r, root.contentForeground.g, root.contentForeground.b, 0.12)

                  Rectangle {
                    width: Math.round(parent.width * root.yearDone)
                    height: parent.height
                    radius: parent.radius
                    color: Style.selectedStateColor(root.contentForeground, Commons.Color.accent)

                    Behavior on width { NumberAnimation { duration: Style.duration(160); easing.type: Easing.OutCubic } }
                  }
                }
              }
            }

            // ---- Memento mori. Only here once someone has gone looking and
            //      given an age; the same rail as the year above it, measured
            //      against a nominal lifetime.
            Item {
              visible: root.birthYear > 0
              width: parent.width
              height: visible ? lifeBlock.height : 0

              Item {
                id: lifeBlock
                anchors.horizontalCenter: parent.horizontalCenter
                width: gridColumn.width
                height: Math.max(lifeLabel.implicitHeight, Style.space(10))

                Text {
                  id: lifeLabel
                  anchors.left: parent.left
                  anchors.verticalCenter: parent.verticalCenter
                  text: Lang.shell("clock.life")
                  textFormat: Text.PlainText
                  color: Qt.darker(root.contentForeground, 1.5)
                  font.family: root.contentFontFamily
                  font.pixelSize: Style.font.bodySmall
                  font.letterSpacing: 1
                }

                Text {
                  id: lifePercent
                  textFormat: Text.PlainText
                  anchors.right: parent.right
                  anchors.verticalCenter: parent.verticalCenter
                  text: Lang.formatNumber(root.lifeDonePercent) + "%"
                  color: root.contentForeground
                  font.family: root.contentFontFamily
                  font.pixelSize: Style.font.bodySmall
                }

                Rectangle {
                  anchors.left: lifeLabel.right
                  anchors.right: lifePercent.left
                  anchors.leftMargin: Style.space(12)
                  anchors.rightMargin: Style.space(12)
                  anchors.verticalCenter: parent.verticalCenter
                  height: Style.space(6)
                  radius: Style.cornerRadius > 0 ? height / 2 : 0
                  color: Qt.rgba(root.contentForeground.r, root.contentForeground.g, root.contentForeground.b, 0.12)

                  Rectangle {
                    width: Math.round(parent.width * root.lifeDone)
                    height: parent.height
                    radius: parent.radius
                    color: Style.selectedStateColor(root.contentForeground, Commons.Color.accent)

                    Behavior on width { NumberAnimation { duration: Style.duration(160); easing.type: Easing.OutCubic } }
                  }
                }

                TapHandler {
                  onDoubleTapped: root.clearLife()
                }

                MouseArea {
                  id: lifeMouse
                  anchors.fill: parent
                  hoverEnabled: true
                  acceptedButtons: Qt.NoButton

                  PanelToolTip {
                    visible: lifeMouse.containsMouse
                    text: "Memento Mori"
                    fontFamily: root.contentFontFamily
                  }
                }
              }
            }

            // ---- Month grid: week numbers down a gutter on the left, then
            //      the seven day columns. Always six rows, so the popup is
            //      exactly as tall in February as it is in August.
            Item {
              width: parent.width
              height: gridColumn.y + gridColumn.height

              WheelHandler {
                onWheel: function(event) {
                  var wheel = Util.wheelSteps(root.wheelAccumulator, event.angleDelta.y)
                  root.wheelAccumulator = wheel.remainder
                  if (wheel.steps !== 0) root.moveMonth(-wheel.steps)
                }
              }

              Column {
                id: gridColumn
                // The meter above is a solid rule; the grid needs room to
                // read as its own block rather than hanging off it.
                y: Style.space(18)
                anchors.horizontalCenter: parent.horizontalCenter
                spacing: Style.space(3)

                Row {
                  id: headerRow
                  spacing: root.cellSpacing

                  // The week-number heading doubles as the week-start toggle.
                  // It is the one control in the panel whose meaning is not
                  // self-evident, so it carries a tooltip naming the day the
                  // click will switch to.
                  Rectangle {
                    width: root.weekColumnWidth
                    height: Style.space(16)
                    radius: Style.cornerRadius
                    color: weekStartMouse.containsMouse
                      ? Style.hoverFillFor(root.contentForeground, Commons.Color.accent)
                      : "transparent"

                    Text {
                      anchors.centerIn: parent
                      textFormat: Text.PlainText
                      text: Lang.shell("clock.weekShort")
                      color: weekStartMouse.containsMouse
                        ? Style.hoverStateColor(root.contentForeground, Commons.Color.accent)
                        : Qt.darker(root.contentForeground, 1.9)
                      font.family: root.contentFontFamily
                      font.pixelSize: Style.font.caption
                      font.letterSpacing: 1
                      font.bold: true
                    }

                    MouseArea {
                      id: weekStartMouse
                      anchors.fill: parent
                      hoverEnabled: true
                      cursorShape: Qt.PointingHandCursor
                      onClicked: root.toggleWeekStart()
                    }

                    PanelToolTip {
                      visible: weekStartMouse.containsMouse
                      text: Lang.shell("clock.startWeeksOn").arg(root.nextWeekStartLabel)
                      fontFamily: root.contentFontFamily
                    }
                  }

                  Item {
                    width: root.gutterWidth
                    height: Style.space(16)
                  }

                  Repeater {
                    model: root.weekdays

                    Text {
                      textFormat: Text.PlainText
                      required property var modelData
                      width: root.cellWidth
                      height: Style.space(16)
                      horizontalAlignment: Text.AlignHCenter
                      verticalAlignment: Text.AlignVCenter
                      text: root.weekdayLabel(modelData)
                      color: Qt.darker(root.contentForeground, 1.5)
                      font.family: root.contentFontFamily
                      font.pixelSize: Style.font.caption
                      font.letterSpacing: 1
                      font.bold: true
                    }
                  }
                }

                // Six rows of the tape of weeks. A row is kept by its first day
                // and only its cells' values change, so a roll builds no more
                // than the weeks it brings in.
                Item {
                  id: tape
                  readonly property int pitch: root.cellHeight + gridColumn.spacing
                  width: headerRow.width
                  height: 6 * pitch - gridColumn.spacing
                  clip: true

                  Repeater {
                    model: ScriptModel { values: root.weeks; objectProp: "key" }

                    Row {
                      id: weekRow
                      required property var modelData
                      y: (modelData.index - root.tapeAt) * tape.pitch
                      spacing: root.cellSpacing

                      Text {
                        textFormat: Text.PlainText
                        width: root.weekColumnWidth
                        height: root.cellHeight
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                        text: Lang.formatNumber(modelData.week)
                        color: Qt.darker(root.contentForeground, 1.9)
                        font.family: root.contentFontFamily
                        font.pixelSize: Style.font.caption
                      }

                      Item {
                        width: root.gutterWidth
                        height: root.cellHeight
                      }

                      Repeater {
                        model: 7

                        Rectangle {
                          id: dayCell
                          required property int index
                          readonly property var modelData: weekRow.modelData.days[index]
                          readonly property var mark: root.taskMarks[modelData.key]
                          // "holiday" (filled dot, bold accent number), "ring" or "".
                          readonly property string holiday: root.holidayMarks[modelData.key] || ""
                          // Today is filled with the accent, its number and
                          // dots in the background color so they read on it.
                          readonly property bool lit: modelData.today && modelData.inMonth
                          // Up to three dots: open tasks first (filled), then
                          // the done ones a list filter brings (hollow).
                          readonly property var dots: mark
                            ? mark.lists.map(function(l) { return { list: l, done: false } })
                                .concat(mark.doneLists.map(function(l) { return { list: l, done: true } })).slice(0, 3)
                            : []

                          width: root.cellWidth
                          height: root.cellHeight
                          radius: Style.cornerRadius
                          // The selected day is outlined, not filled, so it
                          // stays apart from today, the one filled day.
                          color: dayMouse.containsMouse && !lit ? Style.hoverFillFor(root.contentForeground, Commons.Color.accent) : "transparent"
                          border.width: modelData.key === root.selectedKey ? Style.spacing.hairline : 0
                          border.color: Style.normalBorderFor(root.contentForeground, Commons.Color.accent)

                          // Inset, so the selection outline shows around it.
                          Rectangle {
                            objectName: "todayFill"
                            visible: opacity > 0
                            opacity: dayCell.lit ? 1 : 0
                            Behavior on opacity { enabled: root.rolling; NumberAnimation { duration: Style.duration(200) } }
                            anchors.fill: parent
                            anchors.margins: Style.space(3)
                            radius: Style.cornerRadius
                            color: dayMouse.containsMouse ? Qt.lighter(Commons.Color.accent, 1.15) : Commons.Color.accent
                          }

                          MouseArea {
                            id: dayMouse
                            anchors.fill: parent
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: root.selectDay(dayCell.modelData)
                          }

                          Row {
                            // Days of the months around show theirs too, faded
                            // like their number, so what comes next is seen early.
                            visible: dayCell.dots.length > 0
                            opacity: dayCell.modelData.inMonth ? 1 : 0.45
                            Behavior on opacity { enabled: root.rolling; NumberAnimation { duration: Style.duration(200) } }
                            anchors.horizontalCenter: parent.horizontalCenter
                            anchors.bottom: parent.bottom
                            anchors.bottomMargin: Style.space(4)
                            spacing: Style.space(3)

                            Repeater {
                              model: dayCell.dots

                              // A dot per task in its list's color; a past day's
                              // open ones stay urgent.
                              Rectangle {
                                required property var modelData
                                readonly property color tint: dayCell.lit ? Commons.Color.background
                                  : !modelData.done && dayCell.mark.overdue ? Commons.Color.urgent : root.listColorFor(modelData.list)
                                objectName: modelData.done ? "doneDot" : "openDot"
                                // A ring needs more room than a dot to read.
                                anchors.verticalCenter: parent.verticalCenter
                                width: Style.space(modelData.done ? 6 : 3)
                                height: width
                                radius: width / 2
                                color: modelData.done ? "transparent" : tint
                                border.width: modelData.done ? Style.spacing.hairline : 0
                                border.color: tint
                              }
                            }
                          }

                          // A holiday's filled dot or a ring, in the corner.
                          Rectangle {
                            objectName: dayCell.holiday === "holiday" ? "holidayDot" : "holidayRing"
                            visible: dayCell.holiday !== ""
                            opacity: dayCell.modelData.inMonth ? 1 : 0.45
                            Behavior on opacity { enabled: root.rolling; NumberAnimation { duration: Style.duration(200) } }
                            anchors.top: parent.top
                            anchors.right: parent.right
                            anchors.margins: Style.space(5)
                            width: Style.space(5)
                            height: width
                            radius: width / 2
                            readonly property color tint: dayCell.lit ? Commons.Color.background : Commons.Color.accent
                            color: dayCell.holiday === "holiday" ? tint : "transparent"
                            border.width: dayCell.holiday === "holiday" ? 0 : Style.spacing.hairline
                            border.color: tint
                          }

                          Text {
                            textFormat: Text.PlainText
                            anchors.centerIn: parent
                            anchors.verticalCenterOffset: dayCell.dots.length > 0 ? -Style.space(3) : 0
                            text: Lang.formatNumber(modelData.day)
                            color: dayCell.lit ? Commons.Color.background
                              : dayCell.holiday === "holiday" && modelData.inMonth ? Commons.Color.accent
                              : modelData.inMonth
                              ? (modelData.weekend ? Qt.darker(root.contentForeground, 1.45) : root.contentForeground)
                              : Qt.darker(root.contentForeground, 2.2)
                            Behavior on color { enabled: root.rolling; ColorAnimation { duration: Style.duration(200) } }
                            font.family: root.contentFontFamily
                            font.pixelSize: Style.font.body
                            font.bold: modelData.today || dayCell.holiday === "holiday"
                          }
                        }
                      }
                    }
                  }
                }
              }

              // Hairline down the week-number gutter, drawn only beside the
              // day rows so it does not cut through the header band. Placed
              // by x, so it follows the rows to the right edge when mirrored.
              Rectangle {
                readonly property real gutterOffset: root.weekColumnWidth + root.cellSpacing + Math.round((root.gutterWidth - width) / 2)
                x: LayoutMirroring.enabled
                  ? gridColumn.x + gridColumn.width - gutterOffset - width
                  : gridColumn.x + gutterOffset
                y: gridColumn.y + headerRow.height + gridColumn.spacing
                width: Style.spacing.hairline
                height: gridColumn.height - headerRow.height - gridColumn.spacing
                color: root.contentForeground
                opacity: 0.1
              }
            }

            // ---- Month stepping, spanning the grid it drives. The chevrons
            //      sit on the grid's outer bounds, the same edges the year
            //      rail above uses, so the row reads as the panel's other
            //      full-width rail instead of a cluster floating in space.
            //      The label is centered and fixed-width, so it holds still
            //      from "MAY" to "SEPTEMBER".
            Item {
              width: parent.width
              height: monthNav.height

              Item {
                id: monthNav
                anchors.horizontalCenter: parent.horizontalCenter
                width: gridColumn.width
                height: monthLabel.implicitHeight + Style.space(10)

                RollingText {
                  id: monthLabel
                  anchors.horizontalCenter: parent.horizontalCenter
                  anchors.verticalCenter: parent.verticalCenter
                  whole: true
                  rolls: root.rolling
                  direction: root.rollDirection
                  text: root.monthYearLabel.toUpperCase()
                  color: Qt.darker(root.contentForeground, 1.4)
                  font.family: root.contentFontFamily
                  font.pixelSize: Style.font.body
                  font.letterSpacing: 1
                }

                PanelActionButton {
                  // Pulled out by the button's own padding so the glyph, not
                  // its hit box, lines up with the "2026" on the year rail.
                  anchors.left: parent.left
                  anchors.leftMargin: -Style.space(8)
                  anchors.verticalCenter: parent.verticalCenter
                  // Previous points back along the reading direction.
                  iconText: Lang.rightToLeft ? "󰅂" : "󰅁"
                  tooltipText: Lang.shell("clock.previousMonth")
                  foreground: root.contentForeground
                  fontFamily: root.contentFontFamily
                  onClicked: root.moveMonth(-1)
                }

                PanelActionButton {
                  anchors.right: parent.right
                  anchors.rightMargin: -Style.space(8)
                  anchors.verticalCenter: parent.verticalCenter
                  iconText: Lang.rightToLeft ? "󰅁" : "󰅂"
                  tooltipText: Lang.shell("clock.nextMonth")
                  foreground: root.contentForeground
                  fontFamily: root.contentFontFamily
                  onClicked: root.moveMonth(1)
                }
              }
            }
          }

          Item {
            width: root.paneGap * 2
            height: calendarColumn.implicitHeight

            Rectangle {
              anchors.horizontalCenter: parent.horizontalCenter
              width: Style.spacing.hairline
              height: parent.height
              color: root.contentForeground
              opacity: 0.1
            }
          }

          TaskColumn {
            id: taskColumn
            // Whatever the calendar leaves, so the panel padding never clips it.
            width: calendarScroll.width - root.railWidth - root.railGap - calendarColumn.width - root.paneGap * 2
            height: calendarColumn.implicitHeight
            db: root.taskDb
            listFilter: root.listFilter
            lists: root.taskLists
            listColor: function(listId) { return root.listColorFor(listId) }
            onNewListRequested: listRail.startAdd()
            day: root.selectedKey
            holidays: Holidays.entriesOn(holidayFile.data, root.selectedKey, root.holidayOptions)
            todayKey: root.todayKey
            labelLocale: root.labelLocale
            weekStart: root.weekStart
            foreground: root.contentForeground
            fontFamily: root.contentFontFamily
            revision: root.taskRevision
            onEdited: root.taskRevision++
            onDayCleared: dayDone.restart()
            onLeaveRequested: keyCatcher.forceActiveFocus()
            dialogHost: keyCatcher
            dialogScrim: root.dialogScrim
            soundOn: root.soundOn
            soundVolume: root.soundVolume / 100
            // The day's habits, above its tasks; hidden while a list is filtered.
            listHeader: Component {
              HabitSection {
                id: habitSection
                db: root.taskDb
                day: root.selectedKey
                todayKey: root.todayKey
                revision: root.taskRevision
                filtered: root.listFilter !== null
                collapsed: root.habitsCollapsed
                menuHost: keyCatcher
                foreground: root.contentForeground
                fontFamily: root.contentFontFamily
                soundOn: root.soundOn
                soundVolume: root.soundVolume / 100
                onEdited: root.taskRevision++
                onCollapseRequested: collapsed => root.setHabitsCollapsed(collapsed)
                onEditRequested: function(habitId) {
                  habitsPage.reset()
                  root.habitsOpen = true
                  habitsPage.openEdit(habitId)
                }

                // A menu left open closes when the panel opens again.
                Connections {
                  target: root
                  function onReopened() { habitSection.closeMenu() }
                }
              }
            }
          }
        }
      }
    }
  }
}
