import QtQuick
import Quickshell.Io
import qs.Commons as Commons
import "ListStore.js" as ListStore

// The theme's palette by name (red, yellow, green, cyan, blue, magenta from
// colors.toml), so a list's color follows the theme. Commons.Color keeps only
// the foundational colors, so this reads the file itself, and again whenever
// the theme switches (the foundational colors change with it).
QtObject {
  id: root

  // A theme without a name falls back to these.
  readonly property var fallback: ({
    red: "#c86464", yellow: "#c8a050", green: "#78a064",
    cyan: "#5aa0a0", blue: "#6482c8", magenta: "#a064a0"
  })
  property var palette: fallback

  function color(name) {
    return root.palette[name] || root.fallback[name] || Commons.Color.accent
  }

  function load(raw) {
    var next = {}
    var lines = String(raw || "").split("\n")
    for (var i = 0; i < lines.length; i++) {
      var match = lines[i].match(/^\s*([a-z]+)\s*=\s*["']?(#[0-9A-Fa-f]{6})["']?\s*(?:#.*)?$/)
      if (match && ListStore.COLORS.indexOf(match[1]) !== -1) next[match[1]] = match[2]
    }
    root.palette = next
  }

  property FileView file: FileView {
    path: Commons.Color.currentThemePath + "/colors.toml"
    printErrors: false
    onLoaded: root.load(text())
  }

  property Connections themeSwitch: Connections {
    target: Commons.Color
    function onAccentChanged() { root.file.reload() }
    function onBackgroundChanged() { root.file.reload() }
  }
}
