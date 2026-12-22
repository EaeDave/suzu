import QtQuick
import Quickshell

// Plays the plugin's own sounds, so an install needs nothing from the system
// but the player. All are mono and equally loud (about -21 LUFS in their
// loudest 0.4 s), so none stands out; `volume` scales them all alike.
QtObject {
  id: root

  // Tests swap the player for a recorder.
  property string player: "pw-play"
  // Off plays nothing; volume runs 0 to 1.
  property bool enabled: true
  property real volume: 1
  readonly property string dir: decodeURIComponent(Qt.resolvedUrl(".").toString().replace(/^file:\/\//, ""))

  // The path of a sound by name: complete, wont-do, delete, reminder, important.
  function file(name) {
    return root.dir + name + ".wav"
  }

  // The player's arguments for a sound at a volume.
  function command(name, volume) {
    return [root.player, "--volume", Number(volume).toFixed(2), root.file(name)]
  }

  // Each sound by name, just before it plays.
  signal played(string name)

  function play(name) {
    if (!root.enabled) return
    root.played(name)
    Quickshell.execDetached(root.command(name, root.volume))
  }
}
