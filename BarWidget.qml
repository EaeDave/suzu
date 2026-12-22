import QtQuick
import Quickshell
import Quickshell.Hyprland
import Quickshell.Io
import qs.Commons
import qs.Ui
import "Model.js" as Model
import "brand"
import "tasks/TaskStore.js" as TaskStore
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
    onStruck: quiet.running = true
  }

  // At a task's own time the bar's bell comes down and rings, unless Do Not
  // Disturb hides the notice. Every bar runs a clock and only the first to
  // check strikes, so it asks them all: the one on the screen in use lets it
  // down and chimes as it rings. With none, the chime is right away.
  Process {
    id: quiet
    command: [reminderClock.omarchyPath + "/bin/omarchy-shell", "notifications", "isDnd"]
    stdout: StdioCollector {
      onStreamFinished: {
        if (text.trim() === "on") return
        var bars = root.bar && typeof root.bar.moduleWidgets === "function" ? root.bar.moduleWidgets(root.moduleName) : [root]
        if (!bars.some(function(widget) { return widget.dropBell() })) reminderClock.chime()
      }
    }
  }

  // Asks the bar to say when a fullscreen window covers it (underFullscreen).
  readonly property bool acceptsUnderFullscreen: true
  // 1 while the bell is down, on its way to the bar's little one.
  property real bellAway: bellDrop.item && bellDrop.item.out ? 1 : 0
  Behavior on bellAway { NumberAnimation { duration: Style.duration(280); easing.type: Easing.InOutSine } }

  // Nowhere to hang from, or something in its place: the panel opens right there.
  readonly property bool bellBlocked: !root.bar || root.bar.position !== "top" || root.bar.barHidden === true
    || root.bar.sessionLocked === true || root.underFullscreen || root.opened
  onBellBlockedChanged: if (root.bellBlocked) bellDrop.active = false

  // The notice's chime waits for the bell to ring; a bell taken away before
  // that leaves it to play right then.
  property bool chimeOwed: false

  // Whether this bar let its bell down.
  function dropBell() {
    var screen = root.QsWindow.window ? root.QsWindow.window.screen : null
    var focused = Hyprland.focusedMonitor
    if (!screen || (focused && Hyprland.monitorFor(screen) !== focused)) return false
    // One still down has rung already, or is about to: this chime is its own.
    if (root.bellBlocked || bellDrop.active || !pendingRow.visible || Style.duration(1) === 0) return false
    bellDrop.active = true
    root.chimeOwed = bellDrop.item !== null
    return root.chimeOwed
  }

  function payChime() {
    if (root.chimeOwed) reminderClock.chime()
    root.chimeOwed = false
  }

  LazyLoader {
    id: bellDrop
    onActiveChanged: if (!active) root.payChime()

    BellDrop {
      screen: root.QsWindow.window.screen
      middle: barMark.mapToItem(null, barMark.width / 2, 0).x
      barSize: root.barSize
      onRang: root.payChime()
      // Not while its own animation or timer is still running this.
      onDone: Qt.callLater(function() { bellDrop.active = false })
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
    function habitStep(id: string, day: string): void {
      if (reminderClock.stepHabit(id, day)) root.broadcast("reload")
    }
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
