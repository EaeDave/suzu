import QtQuick
import qs.Commons
import qs.Commons as Commons
import qs.Ui
import "HabitStore.js" as HabitStore
import "../tasks"
import "../tasks/Icons.js" as Icons

// Making or changing a habit: icon and name; done in one go or up to an
// amount, with its unit and how much each + adds; on which weekdays. Enter
// in a field or Save keeps it; the page's ‹ or Esc leaves without saving.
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
    nameField.forceActiveFocus()
  }

  function fields() {
    return {
      title: nameField.text,
      icon: root.icon,
      mode: root.mode,
      goal: String(goalField.text).replace(",", "."),
      unit: unitField.text,
      step: String(stepField.text).replace(",", "."),
      days: root.days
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
