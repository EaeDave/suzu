import QtQuick
import Quickshell

// Plays the plugin's own sounds, so an install needs nothing from the system
// but the player. All are mono at the same loudness (-22 LUFS), so none is
// louder than another.
QtObject {
  id: root

  // Tests swap the player for a recorder.
  property string player: "pw-play"
  readonly property string dir: decodeURIComponent(Qt.resolvedUrl(".").toString().replace(/^file:\/\//, ""))

  // The path of a sound by name: complete, wont-do, delete, reminder.
  function file(name) {
    return root.dir + name + ".wav"
  }

  // Each sound by name, just before it plays.
  signal played(string name)

  function play(name) {
    root.played(name)
    Quickshell.execDetached([root.player, root.file(name)])
  }
}
