import QtQuick
import "../tasks/TaskStore.js" as TaskStore
import "SyncClient.js" as SyncClient

// Runs the sync with the Suzu server, with the panel open or closed: a few
// seconds after anything changes here, when the panel opens (syncNow), as
// soon as the server says another device changed something (a GET /sync/wait
// held open), and every 5 minutes in case that wait is not possible. Off by
// default; the settings turn it on. A failed sync waits longer each time
// (SyncClient backoff). A bar per monitor each runs one; SyncClient lets one
// sync and one wait run at a time and the rest only show its result.
Item {
  id: root

  property var db: TaskStore.open()
  // Tests swap the clock.
  property var now: function() { return Date.now() }
  property int checkEvery: 3000
  property int pullEvery: 300000
  // Give up on a request that hangs (Cloudflare holds a dead origin for long).
  property int requestTimeout: 20000
  // Hold the wait for changes from elsewhere; tests turn it off.
  property bool listen: true
  // The server answers a wait within 25 s; past this it is lost.
  property int waitTimeout: 40000
  // After a 404 to the wait, ask again this much later.
  property int waitRetry: 600000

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
    root.listenNow()
  }

  // Opens the shell's wait for changes from elsewhere unless one is open, a
  // sync is out (its rev is about to move), or it failed or found no wait
  // (404) recently.
  function listenNow() {
    var shared = SyncClient.shared
    if (!root.listen || shared.wait || shared.busy || root.now() < shared.waitAfter) return false
    var settings = SyncClient.settings(root.db)
    if (!settings.on || settings.url === "" || settings.token === "") return false
    var wait = { owner: root, url: settings.url, token: settings.token, done: false, xhr: new XMLHttpRequest(), watchdog: null }
    shared.wait = wait
    wait.watchdog = timeoutTimer.createObject(root, { interval: root.waitTimeout })
    wait.watchdog.triggered.connect(function() { root.endWait(wait, 0) })
    wait.xhr.onreadystatechange = function() {
      if (wait.xhr.readyState === XMLHttpRequest.DONE) root.endWait(wait, wait.xhr.status)
    }
    wait.xhr.open("GET", settings.url + "/sync/wait?rev=" + settings.rev)
    wait.xhr.setRequestHeader("Authorization", "Bearer " + settings.token)
    wait.xhr.send()
    return true
  }

  // Ends `wait` with its HTTP status: 0 when no answer came, -1 when dropped
  // here (sync off, another server, the bar gone).
  function endWait(wait, status) {
    if (wait.done) return
    wait.done = true
    var shared = SyncClient.shared
    if (shared.wait === wait) shared.wait = null
    wait.watchdog.destroy()
    if (wait.xhr.readyState !== XMLHttpRequest.DONE) wait.xhr.abort()
    if (status < 0) return
    // An older server, or a proxy mid-redeploy: the 5-minute pull stays and
    // the wait is tried again later.
    if (status === 404) {
      shared.waitAfter = root.now() + root.waitRetry
      return
    }
    if (status !== 200 && status !== 204) {
      shared.waitFailures++
      shared.waitAfter = root.now() + SyncClient.backoff(shared.waitFailures)
      return
    }
    shared.waitFailures = 0
    var rev = -1
    try { rev = Number(JSON.parse(wait.xhr.responseText).rev) } catch (e) {}
    // A rev this computer already has came from its own sync: wait again.
    if (status === 204 || rev === SyncClient.settings(root.db).rev) return root.listenNow()
    // The sync's finish() opens the next wait. A sync held back by its
    // backoff holds the wait too, or the wait would answer at once again.
    if (!root.syncNow(false) && !shared.busy) shared.waitAfter = shared.lastAttempt + SyncClient.backoff(shared.failures)
  }

  Component.onDestruction: {
    var wait = SyncClient.shared.wait
    if (wait && wait.owner === root) root.endWait(wait, -1)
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
      // A server from before bell_seen refuses the whole request over it: what
      // the bell was told stays here, and the rest goes.
      var seen = changes.filter(function(change) { return change.table === "bell_seen" })
      if (xhr.status === 400 && seen.length > 0) {
        SyncClient.markSent(root.db, seen)
        return root.step(settings, round + 1)
      }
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
      var wait = SyncClient.shared.wait
      if (wait && wait.owner === root && (!settings.on || settings.url !== wait.url || settings.token !== wait.token)) root.endWait(wait, -1)
      if (!settings.on || SyncClient.shared.busy) return
      var pullDue = root.now() - SyncClient.shared.lastOk >= root.pullEvery
      if (pullDue || SyncClient.dirtyCount(root.db) > 0) root.syncNow(false)
      else root.listenNow()
    }
  }
}
