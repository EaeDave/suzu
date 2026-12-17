import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "HabitStore.js" as HabitStore
import "../tasks"
import "../tasks/Icons.js" as Icons

// Making or changing a habit: icon and name; done in one go or up to an
// amount, with its unit and how much each + adds; on which weekdays; and its
// reminder times, spread from a first to a last time (as many as the goal by
// default), each one removable, more added by hand. Enter in a field or Save
// keeps it; the page's ‹ or Esc leaves without saving.
FocusScope {
  id: root

  property color foreground: Commons.Color.foreground
  property string fontFamily: Style.font.family
  property var labelLocale: Qt.locale()
  // The calendar's first weekday, so the day chips match it.
  property int weekStart: 1

  // What the form holds; load() fills it.
  property string icon: ""
  property string mode: "goal"
  property var days: HabitStore.ALL_DAYS
  property var times: []
  property string error: ""

  // The validated fields ({ title, icon, mode, goal, unit, step, days }).
  signal saveRequested(var fields)

  readonly property color dimmed: Qt.darker(foreground, 1.5)

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("../i18n") }

  function numberText(value) {
    return String(value)
  }

  // null starts a new habit: 12 copos a day is the common case, so the goal
  // mode with step 1 comes ready.
  function load(habit) {
    root.error = ""
    iconMenu.visible = false
    nameField.text = habit ? habit.title : ""
    root.icon = habit ? habit.icon : ""
    root.mode = habit ? habit.mode : "goal"
    goalField.text = habit && habit.mode === "goal" ? root.numberText(habit.goal) : ""
    unitField.text = habit ? habit.unit : ""
    stepField.text = habit && habit.mode === "goal" ? root.numberText(habit.step) : "1"
    root.days = habit ? habit.days.slice() : HabitStore.ALL_DAYS.slice()
    root.times = habit && habit.times ? habit.times.slice() : []
    fromField.text = "08:00"
    toField.text = "22:00"
    countField.text = ""
    addTimeField.visible = false
    nameField.forceActiveFocus()
  }

  // How many reminders by default: one per step up to the goal (12 copos, 12
  // reminders), when that is a whole number the day can hold; otherwise one.
  function defaultCount() {
    var goal = Number(String(goalField.text).replace(",", "."))
    var step = Number(String(stepField.text).replace(",", "."))
    var count = root.mode === "goal" && goal > 0 && step > 0 ? goal / step : 1
    return Math.floor(count) === count && count <= HabitStore.MAX_TIMES ? count : 1
  }

  // Replaces the times with `count` spread from the first to the last time.
  function spread() {
    var count = String(countField.text).trim() === "" ? root.defaultCount() : Number(countField.text)
    try {
      root.times = HabitStore.spreadTimes(fromField.text, toField.text, count)
    } catch (e) {
      root.error = strings.t("habitTimesBad")
      return false
    }
    root.error = ""
    return true
  }

  function removeTime(time) {
    root.times = root.times.filter(function(t) { return t !== time })
  }

  function addTime(text) {
    var time = String(text).trim()
    try {
      HabitStore.spreadTimes(time, time, 1)
      if (root.times.indexOf(time) === -1 && root.times.length >= HabitStore.MAX_TIMES) throw new Error("full")
    } catch (e) {
      root.error = strings.t("habitTimesBad")
      return false
    }
    if (root.times.indexOf(time) === -1) root.times = root.times.concat([time]).sort()
    root.error = ""
    addTimeField.text = ""
    addTimeField.visible = false
    return true
  }

  function fields() {
    return {
      title: nameField.text,
      icon: root.icon,
      mode: root.mode,
      goal: String(goalField.text).replace(",", "."),
      unit: unitField.text,
      step: String(stepField.text).replace(",", "."),
      days: root.days,
      times: root.times
    }
  }

  // The store checks everything; what it refuses shows under the form in
  // plain words, named from the field at fault (never from the error text,
  // which quotes what was typed).
  function save() {
    var f = root.fields()
    try {
      HabitStore.clean(f)
    } catch (e) {
      root.error = strings.t(String(f.title).trim() === "" ? "habitNameNeeded"
        : f.days.length === 0 ? "habitDaysNeeded"
        : f.mode === "goal" && String(f.unit).trim().length > HabitStore.MAX_UNIT ? "habitUnitLong"
        : "habitGoalNeeded")
      return false
    }
    root.error = ""
    root.saveRequested(f)
    return true
  }

  function toggleDay(weekday) {
    var next = root.days.slice()
    var at = next.indexOf(weekday)
    if (at === -1) next.push(weekday)
    else next.splice(at, 1)
    root.days = next
  }

  component Label: Text {
    textFormat: Text.PlainText
    color: root.dimmed
    font.family: root.fontFamily
    font.pixelSize: Style.font.bodySmall
  }

  Column {
    id: form
    width: parent.width
    spacing: Style.space(14)

    Row {
      width: parent.width
      spacing: Style.space(8)

      Rectangle {
        id: iconSlot
        objectName: "habitIconSlot"
        width: nameField.height
        height: width
        radius: Style.cornerRadius
        color: root.icon !== "" ? Qt.rgba(Commons.Color.accent.r, Commons.Color.accent.g, Commons.Color.accent.b, 0.14)
          : slotMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
        border.width: Style.spacing.hairline
        border.color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.2)

        Text {
          anchors.centerIn: parent
          text: root.icon !== "" ? Icons.glyph(root.icon) : "\u{F01F2}"
          color: root.icon !== "" ? Commons.Color.accent : root.dimmed
          font.family: root.fontFamily
          font.pixelSize: Style.font.iconLarge
        }

        MouseArea {
          id: slotMouse
          anchors.fill: parent
          hoverEnabled: true
          cursorShape: Qt.PointingHandCursor
          onClicked: iconMenu.visible = !iconMenu.visible
        }
      }

      TextField {
        id: nameField
        objectName: "habitNameField"
        width: parent.width - iconSlot.width - parent.spacing
        placeholderText: strings.t("habitName")
        maximumLength: HabitStore.MAX_TITLE
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.save()
      }
    }

    Row {
      spacing: Style.space(8)

      Repeater {
        model: HabitStore.MODES

        Rectangle {
          id: modeChip
          required property string modelData
          readonly property bool on: root.mode === modelData
          objectName: "habitMode-" + modelData
          width: modeText.implicitWidth + Style.space(24)
          height: Style.space(26)
          radius: height / 2
          color: on ? Qt.rgba(Commons.Color.accent.r, Commons.Color.accent.g, Commons.Color.accent.b, 0.14) : "transparent"
          border.width: Style.spacing.hairline
          border.color: on ? Commons.Color.accent : Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.25)

          Text {
            id: modeText
            anchors.centerIn: parent
            textFormat: Text.PlainText
            text: strings.t(modeChip.modelData === "once" ? "habitOnce" : "habitGoal")
            color: modeChip.on ? root.foreground : root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }

          MouseArea {
            anchors.fill: parent
            cursorShape: Qt.PointingHandCursor
            onClicked: root.mode = modeChip.modelData
          }
        }
      }
    }

    // The goal, its unit and the step; only for "up to an amount".
    Row {
      visible: root.mode === "goal"
      spacing: Style.space(8)

      TextField {
        id: goalField
        objectName: "habitGoalField"
        width: Style.space(64)
        horizontalAlignment: TextInput.AlignHCenter
        placeholderText: "12"
        inputMethodHints: Qt.ImhFormattedNumbersOnly
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.save()
      }

      TextField {
        id: unitField
        objectName: "habitUnitField"
        width: Style.space(110)
        placeholderText: strings.t("habitUnit")
        maximumLength: HabitStore.MAX_UNIT
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.save()
      }

      Label {
        anchors.verticalCenter: parent.verticalCenter
        leftPadding: Style.space(6)
        text: strings.t("habitEach")
      }

      TextField {
        id: stepField
        objectName: "habitStepField"
        width: Style.space(52)
        horizontalAlignment: TextInput.AlignHCenter
        inputMethodHints: Qt.ImhFormattedNumbersOnly
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.save()
      }
    }

    // The weekdays, in the calendar's order; all on is every day.
    Row {
      spacing: Style.space(4)

      Repeater {
        model: 7

        Rectangle {
          id: dayChip
          required property int index
          readonly property int weekday: (index + root.weekStart) % 7
          readonly property bool on: root.days.indexOf(weekday) !== -1
          objectName: "habitDay-" + weekday
          width: Style.space(26)
          height: width
          radius: width / 2
          color: "transparent"
          border.width: Style.spacing.hairline
          border.color: on ? Commons.Color.accent : Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.25)

          Text {
            anchors.centerIn: parent
            textFormat: Text.PlainText
            text: root.labelLocale.dayName(dayChip.weekday, Locale.NarrowFormat)
            color: dayChip.on ? root.foreground : root.dimmed
            font.family: root.fontFamily
            font.pixelSize: Style.font.caption
          }

          MouseArea {
            anchors.fill: parent
            cursorShape: Qt.PointingHandCursor
            onClicked: root.toggleDay(dayChip.weekday)
          }
        }
      }
    }

    // Reminders: first and last time, how many, and spread them.
    Row {
      spacing: Style.space(8)

      Text {
        anchors.verticalCenter: parent.verticalCenter
        text: "\u{F009C}"
        color: root.times.length > 0 ? Commons.Color.accent : root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.body
      }

      TextField {
        id: fromField
        objectName: "habitFromField"
        width: Style.space(64)
        horizontalAlignment: TextInput.AlignHCenter
        maximumLength: 5
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.spread()
      }

      Label {
        anchors.verticalCenter: parent.verticalCenter
        text: "\u2013"
      }

      TextField {
        id: toField
        objectName: "habitToField"
        width: Style.space(64)
        horizontalAlignment: TextInput.AlignHCenter
        maximumLength: 5
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.spread()
      }

      Label {
        anchors.verticalCenter: parent.verticalCenter
        text: "\u00D7"
      }

      TextField {
        id: countField
        objectName: "habitCountField"
        width: Style.space(48)
        horizontalAlignment: TextInput.AlignHCenter
        placeholderText: String(root.defaultCount())
        maximumLength: 2
        inputMethodHints: Qt.ImhDigitsOnly
        foreground: root.foreground
        font.family: root.fontFamily
        onAccepted: root.spread()
      }

      Button {
        objectName: "habitSpread"
        anchors.verticalCenter: parent.verticalCenter
        iconText: "\u{F0450}"
        bordered: true
        foreground: root.foreground
        fontFamily: root.fontFamily
        onClicked: root.spread()
      }
    }

    // The times, each with ✕; + time adds one by hand.
    Flow {
      width: parent.width
      spacing: Style.space(6)

      Repeater {
        model: root.times

        Rectangle {
          id: timeChip
          required property string modelData
          objectName: "habitTime-" + modelData
          width: timeRow.implicitWidth + Style.space(16)
          height: Style.space(24)
          radius: height / 2
          color: "transparent"
          border.width: Style.spacing.hairline
          border.color: Qt.rgba(root.foreground.r, root.foreground.g, root.foreground.b, 0.25)

          Row {
            id: timeRow
            anchors.centerIn: parent
            spacing: Style.space(6)

            Text {
              anchors.verticalCenter: parent.verticalCenter
              textFormat: Text.PlainText
              text: timeChip.modelData
              color: root.foreground
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }

            Text {
              objectName: "habitTimeRemove"
              anchors.verticalCenter: parent.verticalCenter
              text: "\u{F0156}"
              color: removeMouse.containsMouse ? root.foreground : root.dimmed
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption

              MouseArea {
                id: removeMouse
                anchors.fill: parent
                anchors.margins: -Style.space(4)
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: root.removeTime(timeChip.modelData)
              }
            }
          }
        }
      }

      Text {
        objectName: "habitAddTime"
        visible: !addTimeField.visible && root.times.length < HabitStore.MAX_TIMES
        height: Style.space(24)
        verticalAlignment: Text.AlignVCenter
        textFormat: Text.PlainText
        text: "+ " + strings.t("addTime")
        color: addMouse.containsMouse ? root.foreground : root.dimmed
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption

        MouseArea {
          id: addMouse
          anchors.fill: parent
          hoverEnabled: true
          cursorShape: Qt.PointingHandCursor
          onClicked: {
            addTimeField.visible = true
            addTimeField.forceActiveFocus()
          }
        }
      }

      TextField {
        id: addTimeField
        objectName: "habitAddTimeField"
        visible: false
        width: Style.space(64)
        height: Style.space(24)
        verticalPadding: 0
        horizontalAlignment: TextInput.AlignHCenter
        placeholderText: "HH:MM"
        maximumLength: 5
        foreground: root.foreground
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption
        onAccepted: root.addTime(addTimeField.text)
      }
    }

    Item {
      width: parent.width
      height: saveButton.height

      Text {
        objectName: "habitError"
        visible: root.error !== ""
        anchors.left: parent.left
        anchors.right: saveButton.left
        anchors.verticalCenter: parent.verticalCenter
        textFormat: Text.PlainText
        text: root.error
        elide: Text.ElideRight
        color: Commons.Color.urgent
        font.family: root.fontFamily
        font.pixelSize: Style.font.bodySmall
      }

      Button {
        id: saveButton
        objectName: "habitSave"
        anchors.right: parent.right
        text: strings.t("save")
        bordered: true
        foreground: root.foreground
        fontFamily: root.fontFamily
        onClicked: root.save()
      }
    }
  }

  // Clicking anywhere else closes the icon grid.
  MouseArea {
    anchors.fill: parent
    visible: iconMenu.visible
    z: 9
    onPressed: iconMenu.visible = false
  }

  IconPicker {
    id: iconMenu
    objectName: "habitIconMenu"
    visible: false
    z: 10
    x: 0
    y: iconSlot.height + Style.space(4)
    selected: root.icon
    foreground: root.foreground
    fontFamily: root.fontFamily
    onPicked: function(key) {
      root.icon = key
      iconMenu.visible = false
    }
  }
}
