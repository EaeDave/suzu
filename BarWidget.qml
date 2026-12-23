import QtQuick
import Quickshell
import Quickshell.Hyprland
import Quickshell.Io
import Quickshell.Wayland
import qs.Commons
import qs.Ui
import "Model.js" as Model
import "brand"
import "tasks/TaskStore.js" as TaskStore
import "lists/ListStore.js" as ListStore
import "habits/HabitStore.js" as HabitStore
import "reminders"
import "sync"
import "i18n"

// Date/time label for the bar, and the host for the calendar popup.
//
// Left click reveals the calendar — asking "what is the date?" is what a
// click on a clock means — right click walks the common label formats, and
// middle click opens the timezone picker.
BarWidget {
  id: root
  moduleName: "omarchy.clock"

  property date displayDate: clock.date

  readonly property string configuredFormat: vertical
    ? setting("verticalFormat", "HH\n—\nmm")
    : setting("format", "dddd HH:mm")
  readonly property string configuredAltFormat: vertical
    ? setting("verticalFormatAlt", "dd\nMMM\n'W'ww\n''yy")
    : setting("formatAlt", "d MMMM 'W'ww yyyy")

  readonly property var formatRing: Model.clockFormatRing(configuredFormat, configuredAltFormat, Model.clockFormats(vertical))

  // What the bar shows is what shell.json stores, so a cycled format is the
  // format from then on rather than something that reverts on restart.
  readonly property string activeFormat: configuredFormat

  // A seconds label needs the clock to tick sixty times as often, and a
  // repaint a second is a price only the formats that print seconds pay.
  readonly property bool showsSeconds: Model.clockNeedsSeconds(activeFormat)
  readonly property string displayText: formatted(displayDate)
  readonly property var verticalLines: displayText.split("\n")

  // What is left today goes after the time, beside Suzu's bell, faint, and red
  // once one is late.
  // Recounted on the clock's tick (a new day, a task turning late) and
  // whenever the panel's tasks change, which includes rows a sync brings.
  // shortcut: another monitor's bar catches an edit at the next minute, share
  // the revision across bars if that ever shows.
  readonly property var pending: {
    var panel = panelLoader.item
    if (!panel) return { count: 0, late: false }
    panel.taskRevision
    return TaskStore.pendingCount(panel.taskDb, minuteStamp.slice(0, 10))
  }
  // The minute, so a format with seconds does not recount every second.
  readonly property string minuteStamp: Qt.formatDateTime(displayDate, "yyyy-MM-dd HH:mm")
  readonly property int barMarkSize: Math.round(timeMetrics.tightBoundingRect("0").height) + 3
  readonly property string pendingText: pending.count > 0 ? Lang.formatNumber(pending.count) : ""
  // In a vertical bar the bell takes a line of its own, "" here.
  readonly property var stackLines: pendingText !== "" ? verticalLines.concat(["", pendingText]) : verticalLines

  function refresh() {
    displayDate = new Date()
    if (panelLoader.item && panelLoader.item.refresh) panelLoader.item.refresh()
  }

  // The timer stops during suspend, so after a wake the label kept the time
  // from before it for up to a minute. Resyncing re-reads the time and arms
  // its next tick from now, and onDateChanged below puts the result on the
  // label. Unlike refresh() this leaves a month the user is browsing in the
  // calendar where it is.
  function resync() {
    clock.resync()
    reminderClock.resync()
    if (panelLoader.item && panelLoader.item.resync) panelLoader.item.resync()
  }

  function cycleFormat() {
    var current = String(configuredFormat)
    var next = Model.nextClockFormat(formatRing, current)
    if (next === "" || next === current) return

    var entry = { id: root.moduleName }
    for (var key in root.settings) if (key !== "id") entry[key] = root.settings[key]
    entry[vertical ? "verticalFormat" : "format"] = next

    // Applied locally first so the label changes on the click itself; the
    // shell.json write comes back through the bar as the same value.
    root.settings = entry
    if (root.bar && root.bar.shell && typeof root.bar.shell.updateEntryInline === "function")
      root.bar.shell.updateEntryInline(root.moduleName, entry)
  }

  // Day and month names follow the Omarchy language, not the system locale,
  // which only catches up at the next login.
  readonly property var formatLocale: Qt.locale(Lang.formatLocale)

  // The ISO week goes in as a literal, so its digits are localized here the
  // way Qt localizes the rest of the format.
  function formatted(date) {
    var week = Model.isoWeekLiteral(date.getFullYear(), date.getMonth(), date.getDate())
    week = week.split("").map(function(digit) { return Lang.formatNumber(digit) }).join("")
    return date.toLocaleString(root.formatLocale, activeFormat.replace(/ww/g, week))
  }

  // ---- Calendar popup. Shape contract for shell.summon/hide/toggle
  //      routing: Bar.findPanelWidget requires open/close/opened on the
  //      bar-widget root.
  readonly property bool opened: panelLoader.item ? panelLoader.item.opened === true : false

  function open() {
    if (panelLoader.item) panelLoader.item.open()
  }

  function close() {
    if (panelLoader.item) panelLoader.item.close()
  }

  function togglePanel() {
    if (panelLoader.item) panelLoader.item.toggle()
  }

  function toggleWeekStart() {
    if (panelLoader.item) panelLoader.item.toggleWeekStart()
  }

  // The clock fills more slot than it paints a mark for, at both
  // orientations: horizontally it is a text label in a padded slot, so the
  // dot takes the label width; vertically it is a stack of icon-sized lines,
  // so the dot takes one line — the same mark every icon widget gets, rather
  // than a rule running the height of the whole stack.
  readonly property real openPanelIndicatorWidth: root.vertical ? 0 : timeRow.implicitWidth
  readonly property real openPanelIndicatorHeight: Math.max(Style.space(10), Math.round(Style.bar.iconSlot * 0.55))

  // Forwarded so this widget can stand in for the panel as the bar's popout
  // identity: Bar.requestPopout prefers closeForPopoutSwitch over close, and
  // KeyboardPanel reads popoutSwitchClosing back off its owner.
  readonly property bool popoutSwitchClosing: panelLoader.item ? panelLoader.item.popoutSwitchClosing === true : false

  function closeForPopoutSwitch() {
    if (panelLoader.item) panelLoader.item.closeForPopoutSwitch()
  }

  function injectPanel() {
    var target = panelLoader.item
    if (!target) return
    if ("bar" in target) target.bar = root.bar
    if ("settings" in target) target.settings = root.settings
    if ("anchorItem" in target) target.anchorItem = button
    if ("hostWidget" in target) target.hostWidget = root
  }

  implicitWidth: button.implicitWidth
  implicitHeight: button.implicitHeight

  onBarChanged: injectPanel()
  onSettingsChanged: injectPanel()

  // Here and not in the panel, so reminders fire with the panel never opened.
  ReminderClock {
    id: reminderClock
    barChimes: true
    habitsStay: !root.bar || root.bar.position !== "top" || root.bar.barHidden === true
    onStruck: important => {
      strike.important = important
      strike.running = true
    }
  }

  // ---- The bell that tells. Every notice lets the bar's bell down to ring, and
  //      it stays out while a task that rang waits to be seen (HangingBell).

  function bars() {
    return root.bar && typeof root.bar.moduleWidgets === "function" ? root.bar.moduleWidgets(root.moduleName) : [root]
  }

  // Every bar runs a clock and only the first to check strikes, so it asks them
  // all, unless Do Not Disturb hides the notice: the one on the screen in use
  // rings its bell and chimes with it. With none, the chime is right away.
  Process {
    id: strike
    property bool important: false
    command: [reminderClock.omarchyPath + "/bin/omarchy-shell", "notifications", "isDnd"]
    stdout: StdioCollector {
      onStreamFinished: {
        var quiet = text.trim() === "on"
        root.bars().forEach(function(widget) { widget.quiet = quiet })
        if (quiet) return
        // What just rang is on every bar before any of them moves.
        root.broadcast("reload")
        var rung = root.bars().filter(function(widget) { return widget.ringBell(strike.important) })
        if (rung.length > 0) rung[0].oweChime(strike.important)
        else reminderClock.chime(strike.important)
      }
    }
  }

  // What rang and nobody saw: the tasks, each with its list's name, and today's
  // habits, with their step and how far they are. As text first, so the same
  // ones counted again move nothing.
  readonly property string waitingText: {
    var panel = panelLoader.item
    if (!panel) return "[]"
    panel.taskRevision
    root.minuteStamp
    var db = panel.taskDb
    if (ListStore.pref(db, "reminders.on", true) === false) return "[]"
    var lists = ListStore.lists(db)
    var now = Date.now()
    var today = root.minuteStamp.slice(0, 10)
    var tasks = TaskStore.waiting(db, now).map(function(task) {
      var list = lists.filter(function(l) { return l.id === task.listId })[0]
      return { id: task.id, day: task.day, title: task.title, time: task.time, icon: task.icon, important: task.important, list: list ? list.name : "" }
    })
    var habits = HabitStore.waiting(db, today, TaskStore.waitsSince(db, now), now).map(function(habit) {
      var goal = habit.mode === "goal"
      var far = function(amount) { return goal ? Lang.formatNumber(amount) + "/" + Lang.formatNumber(habit.goal) + (habit.unit ? " " + habit.unit : "") : "" }
      return { id: habit.id, day: today, title: habit.title, time: habit.time, icon: habit.icon, important: false, habit: true,
        step: goal ? "+" + Lang.formatNumber(habit.step) : "", progress: far(habit.amount), stepped: far(habit.amount + habit.step) }
    })
    return JSON.stringify(tasks.concat(habits).sort(function(a, b) { return (a.day + a.time).localeCompare(b.day + b.time) }))
  }
  readonly property var waiting: JSON.parse(waitingText)
  readonly property var starred: waiting.filter(function(task) { return task.important })

  // Do Not Disturb, asked again while something waits: the bell comes out once
  // it is off. Quiet till the first answer.
  property bool quiet: true
  Timer {
    running: root.waiting.length > 0
    repeat: true
    triggeredOnStart: true
    interval: 15000
    onTriggered: askQuiet.running = true
  }
  Process {
    id: askQuiet
    command: strike.command
    stdout: StdioCollector { onStreamFinished: root.quiet = text.trim() === "on" }
  }

  // Seen: here or in the panel, on every bar and, by syncing, everywhere else.
  function see() {
    TaskStore.see(reminderClock.db)
    root.broadcast("reload")
  }
  readonly property bool seeing: root.opened && root.waiting.length > 0
  onSeeingChanged: if (root.seeing) Qt.callLater(root.see)

  // On the tag: a habit takes a step, a task is done.
  function answer(item) {
    if (item.habit) root.stepHabit(item.id, item.day)
    else root.complete(item.id)
  }
  function stepHabit(id, day) {
    if (reminderClock.stepHabit(id, day)) root.broadcast("reload")
  }
  function complete(id) {
    try {
      TaskStore.setDone(reminderClock.db, id, true)
      reminderClock.soundDone()
    } catch (e) {
      // Deleted meanwhile, by a sync: it only leaves the tag.
      console.log("suzu bell: " + e.message)
    }
    root.broadcast("reload")
  }

  // The chime waits for the bell to ring; one taken away before that leaves it
  // to play right then.
  property bool chimeOwed: false
  property bool chimeImportant: false
  function oweChime(important) {
    root.chimeImportant = important
    root.chimeOwed = true
  }
  function payChime() {
    if (root.chimeOwed) reminderClock.chime(root.chimeImportant)
    root.chimeOwed = false
  }

  // Whether this bar's bell rings: on the screen in use, or on every screen that
  // a starred task took.
  function ringBell(important) {
    if (Style.duration(1) === 0) return false
    if (root.curtained) {
      if (important) curtain.item.ring()
      return important
    }
    var screen = root.QsWindow.window ? root.QsWindow.window.screen : null
    if (!screen || root.bellBlocked || !root.focusedHere) return false
    bellDrop.active = true
    if (!bellDrop.item || bellDrop.item.bell.ringing) return false
    bellDrop.item.bell.ring()
    return true
  }
  readonly property bool focusedHere: {
    var screen = root.QsWindow.window ? root.QsWindow.window.screen : null
    return !Hyprland.focusedMonitor || (screen !== null && Hyprland.monitorFor(screen) === Hyprland.focusedMonitor)
  }

  // Asks the bar to say when a fullscreen window covers it (underFullscreen).
  readonly property bool acceptsUnderFullscreen: true
  // 1 while the bell is out, on its way to the bar's little one.
  property real bellAway: root.curtained || (bellDrop.item && bellDrop.item.bell.out) ? 1 : 0
  Behavior on bellAway { NumberAnimation { duration: Style.duration(280); easing.type: Easing.InOutSine } }

  // Nowhere to hang from, or something in its place: the panel opens right there.
  readonly property bool bellBlocked: !root.bar || root.bar.position !== "top" || root.bar.barHidden === true
    || root.bar.sessionLocked === true || root.underFullscreen || root.opened
  onBellBlockedChanged: if (root.bellBlocked) bellDrop.active = false
  readonly property bool bellWaits: root.waiting.length > 0 && !root.quiet && !root.bellBlocked && !root.curtained
  onBellWaitsChanged: if (root.bellWaits) bellDrop.active = true

  // Under the bar's bell, or under the clock when it shows none. Placed again
  // as the clock's text moves it.
  readonly property real bellMiddle: {
    root.displayText
    root.pendingText
    root.width
    root.minuteStamp
    bellDrop.active
    curtain.active
    var from = pendingRow.visible ? barMark : button
    return from.mapToItem(null, from.width / 2, 0).x
  }

  LazyLoader {
    id: bellDrop
    onActiveChanged: if (!active && !root.curtained) root.payChime()

    BellDrop {
      id: drop
      screen: root.QsWindow.window.screen
      middle: root.bellMiddle
      barSize: root.barSize
      bell.tasks: root.bellWaits ? root.waiting : []
      bell.big: root.bellWaits && root.starred.length > 0
      bell.fontFamily: button.fontFamily
      bell.onRang: root.payChime()
      bell.onHit: force => { if (waves.item) waves.item.send(force) }
      bell.onSeen: root.see()
      bell.onAnswered: item => root.answer(item)
      // Not while its own animation is still running this.
      bell.onGone: Qt.callLater(function() { if (!root.bellWaits && !drop.bell.ringing) bellDrop.active = false })
    }
  }

  // A starred one's waves, and the line around the screen while it waits.
  LazyLoader {
    id: waves
    active: root.bellWaits && root.starred.length > 0

    BellWaves {
      screen: root.QsWindow.window.screen
      middle: root.bellMiddle
      from: bellDrop.item ? bellDrop.item.bell.middle : 0
      barSize: root.barSize
    }
  }

  // Two minutes without a touch, and nothing playing: nobody is at the
  // computer, so a starred one takes the whole screen, over a fullscreen window
  // too, and keeps it till someone answers. The lock screen covers it all.
  IdleMonitor {
    id: idle
    timeout: 120
    respectInhibitors: true
  }
  readonly property bool curtainWanted: root.starred.length > 0 && !root.quiet && !!root.bar && root.bar.position === "top"
    && root.bar.barHidden !== true && root.bar.sessionLocked !== true && !root.opened
  readonly property bool curtainDue: root.curtainWanted && idle.isIdle
  property bool curtained: false
  onCurtainDueChanged: if (root.curtainDue) root.hangCurtain()
  function hangCurtain() {
    curtain.active = true
    root.curtained = curtain.item !== null
  }
  onCurtainWantedChanged: {
    if (root.curtained && !root.curtainWanted) curtain.item.close()
  }

  LazyLoader {
    id: curtain
    onActiveChanged: if (!active) root.payChime()

    BellCurtain {
      screen: root.QsWindow.window.screen
      middle: root.bellMiddle
      barSize: root.barSize
      tasks: root.starred
      primary: root.focusedHere
      fontFamily: button.fontFamily
      onRang: root.payChime()
      onSeen: root.see()
      onCompleted: id => root.complete(id)
      onGone: Qt.callLater(function() {
        root.curtained = false
        curtain.active = false
        // Due again while it was closing.
        if (root.curtainDue) root.hangCurtain()
      })
    }
  }

  // The same for syncing with the server; rows it brings reload the panel.
  property alias sync: syncAgent
  Sync {
    id: syncAgent
    onApplied: root.reload()
  }

  // Something changed the tasks or habits from outside the panel (a
  // notice's button): every bar's panel reloads, keeping what it shows.
  function reload() {
    if (panelLoader.item && panelLoader.item.reload) panelLoader.item.reload()
  }

  WallClock {
    id: clock
    step: root.showsSeconds ? 1000 : 60000
    onDateChanged: root.displayDate = date
  }

  Loader {
    id: panelLoader
    active: true
    source: Qt.resolvedUrl("Panel.qml")
    visible: false
    onLoaded: {
      root.injectPanel()
      Qt.callLater(root.injectPanel)
    }
  }

  ShellIpc {
    target: "omarchy.clock"

    function refresh(): void { root.broadcast("refresh") }
    function resync(): void { root.broadcast("resync") }
    function cycleFormat(): void { root.cycleFormat() }
    function toggleWeekStart(): void { root.toggleWeekStart() }
    function open(): void { root.open() }
    function close(): void { root.close() }
    function show(): void { root.open() }
    function hide(): void { root.close() }
    function toggle(): void { root.togglePanel() }
    // A habit notice's button: one step on the notice's day.
    function habitStep(id: string, day: string): void { root.stepHabit(id, day) }
  }

  WidgetButton {
    id: button
    anchors.fill: parent
    bar: root.bar
    // The button's own label takes one color, so the time and the count are
    // drawn here, in both orientations.
    labelVisible: false
    hasVisualContent: root.displayText !== ""
    fixedWidth: root.vertical ? -1 : timeRow.implicitWidth + button.scaledHorizontalMargin * 2
    fixedHeight: root.vertical ? root.stackLines.length * Style.bar.iconSlot : -1
    horizontalMargin: 8.75
    verticalPadding: 8.75
    tooltipText: Lang.shell("clock.toggleFormat")
    // The clock is text to read, not an icon to press, so a click never
    // shrinks it; the format it cycles to, or the panel it opens, is feedback.
    pressFeedbackButtons: Qt.NoButton

    onPressed: function(b) {
      if (b === Qt.RightButton) root.cycleFormat()
      else if (b === Qt.MiddleButton) { if (root.bar) root.bar.run("omarchy-menu-timezone") }
      else root.togglePanel()
    }

    Row {
      id: timeRow
      visible: !root.vertical
      anchors.centerIn: parent
      // As the button's label does: center the figures, not the line box,
      // which keeps room for descenders.
      anchors.verticalCenterOffset: root.displayText.indexOf("\n") !== -1
        ? 0
        : (timeMetrics.descent - timeMetrics.ascent + timeMetrics.tightBoundingRect("0").height) / 2
      spacing: pendingRow.visible ? timeMetrics.averageCharacterWidth : 0

      Text {
        id: timeLabel
        textFormat: Text.PlainText
        text: root.displayText
        color: button.foreground
        font.family: button.fontFamily
        font.pixelSize: button.fontSize
        renderType: Text.NativeRendering
        horizontalAlignment: Text.AlignHCenter
      }

      Row {
        id: pendingRow
        // Beside the middle of a time format that takes more than one line.
        anchors.verticalCenter: parent.verticalCenter
        visible: root.pendingText !== ""
        opacity: root.pending.late ? 1 : 0.45
        spacing: Math.round(timeMetrics.averageCharacterWidth / 2)

        SuzuMark {
          id: barMark
          objectName: "barMark"
          // Out of the bar's lower edge as the big one comes down there.
          opacity: 1 - root.bellAway
          transform: Translate { y: root.bellAway * Style.space(14) }
          // Stands on the figures' baseline, a little taller than them.
          size: root.barMarkSize
          y: Math.round(countLabel.baselineOffset - size + 1)
          color: countLabel.color
        }

        Text {
          id: countLabel
          textFormat: Text.PlainText
          text: root.pendingText
          color: root.pending.late ? button.activeColor : button.foreground
          font: timeLabel.font
          renderType: Text.NativeRendering
        }
      }
    }

    FontMetrics {
      id: timeMetrics
      font: timeLabel.font
    }

    Column {
      visible: root.vertical
      anchors.fill: parent

      Repeater {
        model: root.stackLines

        OpticalGlyph {
          required property string modelData
          required property int index
          readonly property bool isCount: index >= root.verticalLines.length
          width: button.width
          height: Style.bar.iconSlot
          text: modelData
          fontFamily: button.fontFamily
          fontSize: modelData.length > 3
            ? button.fontSize * 0.9
            : button.fontSize
          color: isCount && root.pending.late ? button.activeColor : button.foreground
          opacity: isCount && !root.pending.late ? 0.45 : 1

          SuzuMark {
            visible: parent.isCount && parent.modelData === ""
            anchors.centerIn: parent
            size: root.barMarkSize
            color: parent.color
          }
        }
      }
    }
  }
}
