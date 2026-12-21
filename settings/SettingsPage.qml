import QtQuick
import qs.Commons
import qs.Commons as Commons
import "../i18n"
import qs.Ui
import "../sounds"
import "../lists"
import "../holidays/Holidays.js" as Holidays
import "../holidays/HolidayStore.js" as HolidayStore

// Suzu's settings, icons only: the speaker is the task sounds, the bell the
// reminders. Each has a switch and a volume; releasing a volume plays a sample
// at it. The cloud syncs with a Suzu server: off keeps everything on this
// computer; on shows whether the last sync worked, and asks the server's
// address and token only when they are needed: before the first connect,
// when the server refuses the token, or after the pencil. The globe picks
// Suzu's language: Auto follows Omarchy's. The calendar shows the holidays
// of a state and city, the commemorative dates (a switch) and the owner's own
// holidays, added and deleted here. ‹ or Esc goes back.
// The panel owns the values and saves them.
FocusScope {
  id: root

  property bool soundOn: true
  property int soundVolume: 100
  property bool remindersOn: true
  property int reminderVolume: 100
  property bool syncOn: false
  property string syncUrl: ""
  property string syncToken: ""
  // The Sync agent's status ("off", "syncing", "ok", "error"), when it last
  // worked (ISO) and what failed (SyncClient.errorOf).
  property string syncStatus: "off"
  property string syncLastAt: ""
  property string syncError: ""
  // br.json (HolidayData) and the panel's Holidays.js options: uf, city,
  // commemorative and the own holidays (custom).
  property var holidayData: null
  property var holidayOptions: ({ uf: "", city: "", commemorative: true, custom: [] })
  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  // Tests swap the player for one that plays nothing.
  property alias samplePlayer: sample.player

  // Which control the keyboard is on: sound switch, sound volume, reminder
  // switch, reminder volume, sync switch, language, commemorative dates switch.
  property int cursor: 0
  readonly property int controls: 7
  readonly property int languageIndex: Math.max(0, Lang.choices.findIndex(function(c) { return c.value === Lang.choice }))
  // What is wrong with the address or token typed, "" when nothing.
  property string syncFieldError: ""
  // The pencil opened the address and token to change them.
  property bool syncEditing: false
  readonly property bool syncFormShown: root.syncOn
    && (root.syncUrl === "" || root.syncEditing || root.syncFieldError !== "" || (root.syncStatus === "error" && root.syncError === "token"))
  // Moves on so "2 min ago" keeps counting.
  property double clock: Date.now()

  signal changed(string key, var value)
  signal syncConnect(string url, string token)
  signal backRequested()
  signal samplePlayed(string name)
  signal holidayAdded(string day, string name, bool yearly)
  signal holidayRemoved(string id)

  // The + form for an own holiday is open, and what is wrong with it.
  property bool holidayAdding: false
  property string holidayFieldError: ""
  property bool holidayYearly: true
  readonly property var stateOptions: [{ value: "", label: strings.t("holidayNoState") }]
    .concat(Holidays.STATES.map(function(uf) { return { value: uf, label: uf } }))
  readonly property var cityOptions: [{ value: "", label: strings.t("holidayNoCity") }]
    .concat(Holidays.townsOf(root.holidayData, root.holidayOptions.uf).map(function(t) { return { value: t[0], label: t[1] } }))

  // "15/08" (this year) or "15/08/2026" → "2026-08-15", "" when it is no date.
  function holidayDayOf(text) {
    var match = String(text).trim().match(/^(\d{1,2})\/(\d{1,2})(?:\/(\d{4}))?$/)
    if (!match) return ""
    var pad = function(n) { return (Number(n) < 10 ? "0" : "") + Number(n) }
    var day = (match[3] || new Date().getFullYear()) + "-" + pad(match[2]) + "-" + pad(match[1])
    try { return HolidayStore.checkDay(day) } catch (e) { return "" }
  }

  function addHoliday() {
    var day = root.holidayDayOf(holidayDateField.text)
    var name = holidayNameField.text.replace(/\s+/g, " ").trim()
    if (day === "") root.holidayFieldError = strings.t("holidayBadDate")
    else if (name === "") root.holidayFieldError = strings.t("holidayNeedName")
    else {
      root.holidayFieldError = ""
      root.holidayAdding = false
      holidayDateField.text = ""
      holidayNameField.text = ""
      root.holidayAdded(day, name, root.holidayYearly)
    }
  }

  readonly property color dimmed: Qt.darker(foreground, 1.5)

  readonly property QtObject strings: Lang
  ListColors { id: palette }

  Timer {
    interval: 30000
    running: root.visible && root.syncOn
    repeat: true
    onTriggered: root.clock = Date.now()
  }

  onSyncUrlChanged: urlField.text = root.syncUrl
  onSyncTokenChanged: tokenField.text = root.syncToken
  onVisibleChanged: if (!visible) {
    root.syncEditing = false
    root.holidayAdding = false
    root.holidayFieldError = ""
  }
  onCursorChanged: if (root.activeFocus) scroller.showCursor()

  function setSync(on) {
    root.syncFieldError = ""
    root.syncEditing = false
    root.changed("sync.on", on)
  }

  // Checks what was typed before handing it to the panel.
  function connectSync() {
    var url = urlField.text.trim().replace(/\/+$/, "")
    var token = tokenField.text.trim()
    if (!/^https?:\/\/[^\s/]+(\/\S*)?$/.test(url)) root.syncFieldError = strings.t("syncBadUrl")
    else if (token === "") root.syncFieldError = strings.t("syncNeedToken")
    else {
      root.syncFieldError = ""
      root.syncEditing = false
      root.syncConnect(url, token)
    }
  }

  function agoText(iso) {
    var minutes = Math.floor((root.clock - new Date(iso).getTime()) / 60000)
    if (!(minutes >= 1)) return strings.t("syncJustNow")
    if (minutes < 60) return strings.t("syncMinutesAgo").arg(minutes)
    return strings.t("syncHoursAgo").arg(Math.floor(minutes / 60))
  }

  readonly property string syncStatusText: {
    root.clock
    if (root.syncStatus === "ok") return strings.t("syncSynced").arg(root.agoText(root.syncLastAt))
    if (root.syncStatus === "error") return strings.t(root.syncError === "token" ? "syncErrorToken" : root.syncError === "offline" ? "syncErrorOffline" : "syncErrorServer")
    return strings.t("syncSyncing")
  }

  Sfx {
    id: sample
    onPlayed: name => root.samplePlayed(name)
  }

  function setLanguage(index) {
    var count = Lang.choices.length
    root.changed("language", Lang.choices[(index + count) % count].value)
  }

  function setSound(on) { root.changed("sound.on", on) }
  function setReminders(on) { root.changed("reminders.on", on) }

  function setVolume(key, value, sampleName) {
    root.changed(key, value)
    sample.volume = value / 100
    sample.play(sampleName)
  }

  function handleKey(event) {
    if (event.key === Qt.Key_Escape) {
      root.backRequested()
    } else if (event.key === Qt.Key_Tab || event.key === Qt.Key_Down) {
      root.cursor = (root.cursor + 1) % root.controls
    } else if (event.key === Qt.Key_Backtab || event.key === Qt.Key_Up) {
      root.cursor = (root.cursor + root.controls - 1) % root.controls
    } else if (event.key === Qt.Key_Space || event.key === Qt.Key_Return || event.key === Qt.Key_Enter) {
      if (root.cursor === 0) root.setSound(!root.soundOn)
      else if (root.cursor === 2) root.setReminders(!root.remindersOn)
      else if (root.cursor === 4) root.setSync(!root.syncOn)
      else if (root.cursor === 5) root.setLanguage(root.languageIndex + 1)
      else if (root.cursor === 6) root.changed("holidays.commemorative", !root.holidayOptions.commemorative)
    } else if (event.key === Qt.Key_Left || event.key === Qt.Key_Right) {
      var direction = event.key === Qt.Key_Right ? 1 : -1
      if (root.cursor === 1 && root.soundOn) root.setVolume("sound.volume", soundBar.step(direction), "complete")
      else if (root.cursor === 3 && root.remindersOn) root.setVolume("reminders.volume", reminderBar.step(direction), "reminder")
      else if (root.cursor === 5) root.setLanguage(root.languageIndex + direction)
    } else {
      return
    }
    event.accepted = true
  }

  Keys.onPressed: function(event) { root.handleKey(event) }

  component Glyph: Text {
    textFormat: Text.PlainText
    color: root.foreground
    font.family: root.fontFamily
    font.pixelSize: Style.font.body
  }

  // ‹ and the gear the page opened from, one button back.
  Item {
    id: header
    objectName: "settingsBack"
    x: Style.space(12)
    y: Style.space(10)
    width: headerRow.width
    height: headerRow.height

    MouseArea {
      id: backMouse
      anchors.fill: parent
      anchors.margins: -Style.space(6)
      hoverEnabled: true
      cursorShape: Qt.PointingHandCursor
      onClicked: root.backRequested()
    }

    Row {
      id: headerRow
      spacing: Style.space(10)

      Glyph {
        text: "\u{F0141}"
        color: backMouse.containsMouse ? root.foreground : root.dimmed
      }

      Glyph {
        objectName: "settingsIcon"
        text: "\u{F0493}"
      }
    }
  }

  // The rows scroll when the holidays make them taller than the page.
  Flickable {
    id: scroller
    anchors.top: header.bottom
    anchors.topMargin: Style.space(28)
    anchors.bottom: parent.bottom
    width: parent.width
    contentHeight: rows.implicitHeight + Style.space(18)
    clip: true
    boundsBehavior: Flickable.StopAtBounds

    // The keyboard's switch at the end stays in view.
    function showCursor() {
      if (root.cursor === 6) contentY = Math.max(0, contentHeight - height)
      else if (root.cursor === 0) contentY = 0
    }

  Column {
    id: rows
    anchors.horizontalCenter: parent.horizontalCenter
    width: Math.min(scroller.width - Style.space(48), Style.space(420))
    spacing: Style.space(18)

    // Task sounds.
    Item {
      width: parent.width
      height: soundSwitch.height

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: root.soundOn ? "\u{F057E}" : "\u{F0581}"
        color: root.soundOn ? root.foreground : root.dimmed
      }

      ToggleSwitch {
        id: soundSwitch
        objectName: "soundSwitch"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        checked: root.soundOn
        hasCursor: root.activeFocus && root.cursor === 0
        foreground: root.foreground
        onToggled: root.setSound(!root.soundOn)
      }
    }

    VolumeBar {
      id: soundBar
      objectName: "soundVolume"
      x: Style.space(28)
      value: root.soundVolume
      active: root.soundOn
      hasCursor: root.activeFocus && root.cursor === 1
      foreground: root.foreground
      fontFamily: root.fontFamily
      onMoved: function(value) { root.changed("sound.volume", value) }
      onReleased: function(value) { root.setVolume("sound.volume", value, "complete") }
    }

    Rectangle {
      width: parent.width
      height: Style.spacing.hairline
      color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)
    }

    // Reminders.
    Item {
      width: parent.width
      height: reminderSwitch.height

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: root.remindersOn ? "\u{F009A}" : "\u{F009B}"
        color: root.remindersOn ? root.foreground : root.dimmed
      }

      ToggleSwitch {
        id: reminderSwitch
        objectName: "reminderSwitch"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        checked: root.remindersOn
        hasCursor: root.activeFocus && root.cursor === 2
        foreground: root.foreground
        onToggled: root.setReminders(!root.remindersOn)
      }
    }

    VolumeBar {
      id: reminderBar
      objectName: "reminderVolume"
      x: Style.space(28)
      value: root.reminderVolume
      active: root.remindersOn
      hasCursor: root.activeFocus && root.cursor === 3
      foreground: root.foreground
      fontFamily: root.fontFamily
      onMoved: function(value) { root.changed("reminders.volume", value) }
      onReleased: function(value) { root.setVolume("reminders.volume", value, "reminder") }
    }

    Rectangle {
      width: parent.width
      height: Style.spacing.hairline
      color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)
    }

    // Sync with a Suzu server.
    Item {
      width: parent.width
      height: syncSwitch.height

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: root.syncOn ? "\u{F0163}" : "\u{F0164}"
        color: root.syncOn ? root.foreground : root.dimmed
      }

      Glyph {
        objectName: "syncOffText"
        x: Style.space(28)
        anchors.verticalCenter: parent.verticalCenter
        visible: !root.syncOn
        text: strings.t("syncOff")
        color: root.dimmed
        font.pixelSize: Style.font.caption
      }

      // On: how the last sync went, or what is wrong with what was typed.
      Row {
        x: Style.space(28)
        anchors.verticalCenter: parent.verticalCenter
        spacing: Style.space(8)
        visible: root.syncOn && (root.syncFieldError !== "" || root.syncUrl !== "")

        Rectangle {
          objectName: "syncDot"
          anchors.verticalCenter: parent.verticalCenter
          visible: root.syncFieldError === ""
          width: Style.space(7)
          height: width
          radius: width / 2
          color: root.syncStatus === "ok" ? palette.color("green") : root.syncStatus === "error" ? Commons.Color.urgent : root.dimmed
        }

        Glyph {
          objectName: "syncStatusText"
          text: root.syncFieldError !== "" ? root.syncFieldError : root.syncStatusText
          color: root.syncFieldError !== "" ? Commons.Color.urgent : root.dimmed
          font.pixelSize: Style.font.caption
        }
      }

      // Connected: the pencil brings the address and token back to change.
      Glyph {
        objectName: "syncEdit"
        anchors.right: syncSwitch.left
        anchors.rightMargin: Style.space(16)
        anchors.verticalCenter: parent.verticalCenter
        visible: root.syncOn && !root.syncFormShown
        text: "\u{F0CB6}"
        color: editMouse.containsMouse ? root.foreground : root.dimmed

        MouseArea {
          id: editMouse
          anchors.fill: parent
          anchors.margins: -Style.space(6)
          hoverEnabled: true
          cursorShape: Qt.PointingHandCursor
          onClicked: {
            root.syncEditing = true
            urlField.forceActiveFocus()
          }
        }
      }

      ToggleSwitch {
        id: syncSwitch
        objectName: "syncSwitch"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        checked: root.syncOn
        hasCursor: root.activeFocus && root.cursor === 4
        foreground: root.foreground
        onToggled: root.setSync(!root.syncOn)
      }
    }

    Column {
      objectName: "syncForm"
      x: Style.space(28)
      width: parent.width - x
      spacing: Style.space(8)
      visible: root.syncFormShown

      TextField {
        id: urlField
        objectName: "syncUrlField"
        width: parent.width
        text: root.syncUrl
        placeholderText: "https://"
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: tokenField.forceActiveFocus()
      }

      Row {
        width: parent.width
        spacing: Style.space(8)

        TextField {
          id: tokenField
          objectName: "syncTokenField"
          width: parent.width - connectButton.width - parent.spacing
          text: root.syncToken
          password: true
          placeholderText: strings.t("syncToken")
          foreground: root.foreground
          font.family: root.fontFamily
          onAccepted: root.connectSync()
        }

        Button {
          id: connectButton
          objectName: "syncConnect"
          anchors.verticalCenter: parent.verticalCenter
          text: strings.t("syncConnect")
          bordered: true
          foreground: root.foreground
          fontFamily: root.fontFamily
          onClicked: root.connectSync()
        }
      }
    }

    Rectangle {
      width: parent.width
      height: Style.spacing.hairline
      color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)
    }

    // Suzu's language.
    Item {
      width: parent.width
      height: languageGroup.height

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: "\u{F05CA}"
        color: Lang.pinned ? root.foreground : root.dimmed
      }

      ButtonGroup {
        id: languageGroup
        objectName: "languageGroup"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        options: Lang.choices
        value: Lang.choice
        focusable: false
        cursorIndex: root.activeFocus && root.cursor === 5 ? root.languageIndex : -1
        foreground: root.foreground
        fontFamily: root.fontFamily
        fontSize: Style.font.caption
        onChanged: function(value) { root.changed("language", value) }
      }
    }

    Rectangle {
      width: parent.width
      height: Style.spacing.hairline
      color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.1)
    }

    // Holidays: the state and the city whose holidays the calendar shows.
    Column {
      width: parent.width
      spacing: Style.space(8)

      Item {
        width: parent.width
        height: stateDropdown.height

        Glyph {
          anchors.verticalCenter: parent.verticalCenter
          text: "\u{F00F0}"
          color: root.holidayOptions.uf !== "" ? root.foreground : root.dimmed
        }

        Glyph {
          x: Style.space(28)
          anchors.verticalCenter: parent.verticalCenter
          text: strings.t("holidays")
          font.pixelSize: Style.font.caption
        }

        Dropdown {
          id: stateDropdown
          objectName: "holidayState"
          anchors.right: cityDropdown.left
          anchors.rightMargin: Style.space(8)
          anchors.verticalCenter: parent.verticalCenter
          width: Style.space(96)
          showLabel: false
          options: root.stateOptions
          value: root.holidayOptions.uf
          foreground: root.foreground
          fontFamily: root.fontFamily
          onChanged: function(value) { root.changed("holidays.uf", value) }
        }

        SearchableDropdown {
          id: cityDropdown
          objectName: "holidayCity"
          anchors.right: parent.right
          anchors.verticalCenter: parent.verticalCenter
          width: Style.space(170)
          showLabel: false
          enabled: root.holidayOptions.uf !== ""
          opacity: enabled ? 1 : 0.5
          options: root.cityOptions
          value: root.holidayOptions.city
          placeholderText: strings.t("holidayCitySearch")
          triggerLabel: strings.t("holidayNoCity")
          foreground: root.foreground
          fontFamily: root.fontFamily
          onChanged: function(value) { root.changed("holidays.city", value) }
        }
      }

      Glyph {
        x: Style.space(28)
        text: strings.t("holidaysHelp")
        color: root.dimmed
        font.pixelSize: Style.font.caption
      }
    }

    // Commemorative dates: Mother's Day and the like, on or off.
    Item {
      width: parent.width
      height: Math.max(commemorativeSwitch.height, commemorativeText.height)

      Glyph {
        anchors.verticalCenter: parent.verticalCenter
        text: "\u{F0E7B}"
        color: root.holidayOptions.commemorative ? root.foreground : root.dimmed
      }

      Column {
        id: commemorativeText
        x: Style.space(28)
        anchors.verticalCenter: parent.verticalCenter

        Glyph {
          text: strings.t("holidayCommemorative")
          font.pixelSize: Style.font.caption
        }

        Glyph {
          text: strings.t("holidayCommemorativeHelp")
          color: root.dimmed
          font.pixelSize: Style.font.caption
        }
      }

      ToggleSwitch {
        id: commemorativeSwitch
        objectName: "commemorativeSwitch"
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        checked: root.holidayOptions.commemorative
        hasCursor: root.activeFocus && root.cursor === 6
        foreground: root.foreground
        onToggled: root.changed("holidays.commemorative", !root.holidayOptions.commemorative)
      }
    }

    // My holidays: + adds one (date, name, every year), ✕ deletes.
    Column {
      width: parent.width
      spacing: Style.space(8)

      Item {
        width: parent.width
        height: addHolidayButton.height

        Glyph {
          x: Style.space(28)
          anchors.verticalCenter: parent.verticalCenter
          text: strings.t("holidayMine")
          font.pixelSize: Style.font.caption
        }

        Glyph {
          id: addHolidayButton
          objectName: "holidayAdd"
          anchors.right: parent.right
          anchors.rightMargin: Style.space(6)
          text: "+"
          color: addHolidayMouse.containsMouse || root.holidayAdding ? root.foreground : root.dimmed

          MouseArea {
            id: addHolidayMouse
            anchors.fill: parent
            anchors.margins: -Style.space(6)
            hoverEnabled: true
            cursorShape: Qt.PointingHandCursor
            onClicked: {
              root.holidayAdding = !root.holidayAdding
              root.holidayFieldError = ""
              if (root.holidayAdding) holidayDateField.forceActiveFocus()
            }
          }
        }
      }

      Column {
        objectName: "holidayForm"
        x: Style.space(28)
        width: parent.width - x
        spacing: Style.space(8)
        visible: root.holidayAdding

        Row {
          width: parent.width
          spacing: Style.space(8)

          TextField {
            id: holidayDateField
            objectName: "holidayDateField"
            width: Style.space(110)
            placeholderText: strings.t("holidayDateHint")
            foreground: root.foreground
            font.family: root.fontFamily
            onAccepted: holidayNameField.forceActiveFocus()
          }

          TextField {
            id: holidayNameField
            objectName: "holidayNameField"
            width: parent.width - holidayDateField.width - parent.spacing
            placeholderText: strings.t("holidayName")
            maximumLength: HolidayStore.MAX_NAME
            foreground: root.foreground
            font.family: root.fontFamily
            onAccepted: root.addHoliday()
          }
        }

        Item {
          width: parent.width
          height: holidayConfirm.height

          ToggleSwitch {
            id: yearlySwitch
            objectName: "holidayYearly"
            anchors.verticalCenter: parent.verticalCenter
            checked: root.holidayYearly
            foreground: root.foreground
            onToggled: root.holidayYearly = !root.holidayYearly
          }

          Glyph {
            anchors.left: yearlySwitch.right
            anchors.leftMargin: Style.space(8)
            anchors.verticalCenter: parent.verticalCenter
            text: root.holidayFieldError !== "" ? root.holidayFieldError : strings.t("holidayEveryYear")
            color: root.holidayFieldError !== "" ? Commons.Color.urgent : root.dimmed
            font.pixelSize: Style.font.caption
          }

          Button {
            id: holidayConfirm
            objectName: "holidayConfirm"
            anchors.right: parent.right
            anchors.verticalCenter: parent.verticalCenter
            text: strings.t("holidayAddButton")
            bordered: true
            foreground: root.foreground
            fontFamily: root.fontFamily
            onClicked: root.addHoliday()
          }
        }
      }

      Repeater {
        model: root.holidayOptions.custom

        Item {
          id: customRow
          required property var modelData
          x: Style.space(28)
          width: parent.width - x
          height: customName.implicitHeight

          Glyph {
            id: customDate
            text: customRow.modelData.day.slice(8) + "/" + customRow.modelData.day.slice(5, 7)
            color: root.dimmed
            font.pixelSize: Style.font.caption
          }

          Glyph {
            id: customName
            objectName: "holidayRow"
            x: Style.space(48)
            width: customWhen.x - x - Style.space(8)
            elide: Text.ElideRight
            text: customRow.modelData.name
            font.pixelSize: Style.font.caption
          }

          Glyph {
            id: customWhen
            anchors.right: customRemove.left
            anchors.rightMargin: Style.space(12)
            text: customRow.modelData.yearly ? strings.t("holidayEveryYear") : strings.t("holidayOnlyYear").arg(customRow.modelData.day.slice(0, 4))
            color: root.dimmed
            font.pixelSize: Style.font.caption
          }

          Glyph {
            id: customRemove
            objectName: "holidayRemove"
            anchors.right: parent.right
            anchors.rightMargin: Style.space(6)
            text: "\u2715"
            color: removeMouse.containsMouse ? Commons.Color.urgent : root.dimmed
            font.pixelSize: Style.font.caption

            MouseArea {
              id: removeMouse
              anchors.fill: parent
              anchors.margins: -Style.space(6)
              hoverEnabled: true
              cursorShape: Qt.PointingHandCursor
              onClicked: root.holidayRemoved(customRow.modelData.id)
            }
          }
        }
      }
    }
  }
  }
}
