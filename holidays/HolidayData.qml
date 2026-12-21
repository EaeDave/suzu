import QtQuick
import Quickshell.Io
import "HolidayStore.js" as HolidayStore

// br.json, read and parsed once for the whole shell; every panel after the
// first takes it from HolidayStore.shared.
QtObject {
  id: root

  property var data: HolidayStore.shared.data

  property FileView file: FileView {
    path: root.data ? "" : String(Qt.resolvedUrl("br.json")).replace(/^file:\/\//, "")
    printErrors: false
    onLoaded: {
      HolidayStore.shared.data = JSON.parse(text())
      root.data = HolidayStore.shared.data
    }
  }
}
