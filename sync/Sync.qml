import QtQuick
import "../tasks/TaskStore.js" as TaskStore
import "SyncClient.js" as SyncClient

// Runs the sync with the Suzu server, with the panel open or closed: a few
// seconds after anything changes here, when the panel opens (syncNow), and
// every 5 minutes to bring what other computers changed. Off by default; the
// settings turn it on. A failed sync waits longer each time (SyncClient
// backoff). A bar per monitor each runs one; SyncClient lets one sync at a
// time and the rest only show its result.
Item {
  id: root

  property var db: TaskStore.open()
  // Tests swap the clock.
  property var now: function() { return Date.now() }
  property int checkEvery: 3000
  property int pullEvery: 300000
  // Give up on a request that hangs (Cloudflare holds a dead origin for long).
  property int requestTimeout: 20000

  // "off", "syncing", "ok" or "error"; error is SyncClient.errorOf's word.
  property string status: "off"
  property string lastAt: ""
  property string error: ""
  property int seenRevision: 0

  // Rows from the server changed what the panel shows.
  signal applied()
  // Every request, for the tests: the body sent.
  signal requested(var body)

  function refreshStatus() {
    var shared = SyncClient.shared
    var settings = SyncClient.settings(root.db)
    root.lastAt = shared.lastAt
    root.error = shared.error
    root.status = !settings.on ? "off" : shared.busy ? "syncing" : shared.error !== "" ? "error" : shared.lastAt !== "" ? "ok" : "syncing"
    if (shared.revision !== root.seenRevision) {
      root.seenRevision = shared.revision
      root.applied()
    }
    return settings
  }

  // `force` skips the wait after failures (the panel opened, Connect pressed).
  function syncNow(force) {
    var settings = root.refreshStatus()
    if (!settings.on || settings.url === "" || settings.token === "") return false
    var shared = SyncClient.shared
    var at = root.now()
    // A sync stuck past every timeout is over.
    if (shared.busy && at - shared.busySince < root.requestTimeout * 3) return false
    if (!force && at < shared.lastAttempt + SyncClient.backoff(shared.failures)) return false
    shared.busy = true
    shared.busySince = at
    shared.lastAttempt = at
    root.refreshStatus()
    try {
      root.step(settings, 0)
    } catch (e) {
      // A locked database must not leave every bar waiting on a sync that
      // never started.
      console.log("suzu sync: " + e.message)
      root.finish("server")
    }
    return true
  }

  function finish(error) {
    var shared = SyncClient.shared
    shared.busy = false
    if (error) {
      shared.failures++
      shared.error = error
    } else {
      shared.failures = 0
      shared.error = ""
      shared.lastOk = root.now()
      shared.lastAt = new Date(shared.lastOk).toISOString()
    }
    root.refreshStatus()
  }

  // One request: what is still to send and the cursor; then again while the
  // server has more or rows are left, at most 50 rounds per sync.
  function step(settings, round) {
    var changes = SyncClient.pending(root.db, SyncClient.BATCH)
    var body = { since: settings.rev, changes: changes }
    root.requested(body)
    var xhr = new XMLHttpRequest()
    var done = false
    var watchdog = timeoutTimer.createObject(root, { interval: root.requestTimeout })
    watchdog.triggered.connect(function() {
      if (done) return
      done = true
      xhr.abort()
      root.finish("offline")
    })
    xhr.onreadystatechange = function() {
      if (xhr.readyState !== XMLHttpRequest.DONE || done) return
      done = true
      watchdog.destroy()
      if (xhr.status !== 200) return root.finish(SyncClient.errorOf(xhr.status))
      try {
        // Connect pointed at another server meanwhile: this answer is the old
        // server's and must not mark anything as held by the new one.
        if (SyncClient.settings(root.db).server !== settings.server) return root.finish("")
        var answer = JSON.parse(xhr.responseText)
        var rev = Number(answer.rev) || 0
        var rebuilt = rev < settings.rev
        if (rebuilt) SyncClient.forgetSent(root.db)
        SyncClient.markSent(root.db, changes)
        SyncClient.apply(root.db, answer.changes || [], new Date(root.now()).toISOString())
        SyncClient.setRev(root.db, rev)
        settings.rev = rev
        if ((answer.more || rebuilt || changes.length === SyncClient.BATCH) && round < 49) root.step(settings, round + 1)
        else root.finish("")
      } catch (e) {
        console.log("suzu sync: " + e.message)
        root.finish("server")
      }
    }
    xhr.open("POST", settings.url + "/sync")
    xhr.setRequestHeader("Content-Type", "application/json")
    xhr.setRequestHeader("Authorization", "Bearer " + settings.token)
    xhr.send(JSON.stringify(body))
  }

  Component {
    id: timeoutTimer
    Timer { running: true; repeat: false }
  }

  // Something changed here, or a pull is due.
  Timer {
    interval: root.checkEvery
    running: true
    repeat: true
    onTriggered: {
      var settings = root.refreshStatus()
      if (!settings.on || SyncClient.shared.busy) return
      var pullDue = root.now() - SyncClient.shared.lastOk >= root.pullEvery
      if (pullDue || SyncClient.dirtyCount(root.db) > 0) root.syncNow(false)
    }
  }
}
