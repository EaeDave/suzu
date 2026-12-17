// The server against a real Postgres (server/test/run.sh starts one): who gets
// in, what a sync accepts, the most recent change winning, deletions and paging.
import { test, before, after } from "node:test"
import assert from "node:assert/strict"
import { createServer } from "node:http"
import pg from "pg"
import { createHandler } from "../src/app.js"
import { migrate } from "../src/schema.js"
import { MAX_CHANGES, PAGE } from "../src/sync.js"

const TOKEN = "test-token-0123456789"
let pool, server, base

before(async () => {
  // The next line wipes the database: only the throwaway one run.sh starts.
  assert.equal(process.env.SUZU_TEST_THROWAWAY, "1", "run the tests through server/test/run.sh")
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL })
  await pool.query("DROP SCHEMA public CASCADE; CREATE SCHEMA public")
  await migrate(pool)
  await migrate(pool) // a restart runs it again
  server = createServer(createHandler({ pool, token: TOKEN, log: { error() {} } }))
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve))
  base = `http://127.0.0.1:${server.address().port}`
})

after(async () => {
  await new Promise((resolve) => server.close(resolve))
  await pool.end()
})

function post(body, token = TOKEN) {
  return fetch(`${base}/sync`, {
    method: "POST",
    headers: token ? { authorization: `Bearer ${token}`, "content-type": "application/json" } : {},
    body: typeof body === "string" ? body : JSON.stringify(body)
  })
}

async function syncOk(body) {
  const res = await post(body)
  assert.equal(res.status, 200, await res.clone().text())
  return res.json()
}

let counter = 0
function task(extra = {}) {
  counter++
  return {
    id: `t-${counter}`, title: `Tarefa ${counter}`, day: "2026-12-20", important: 0, done_at: null, time: null, repeat: null,
    created_at: "2026-12-17T10:00:00.000Z", series_id: null, wont_do: 0, reminders: null, list_id: null, icon: null,
    updated_at: "2026-12-17T10:00:00.000Z", deleted_at: null, ...extra
  }
}

test("health answers without a token; other paths are not found", async () => {
  assert.equal((await fetch(`${base}/health`)).status, 200)
  assert.equal((await fetch(`${base}/nope`)).status, 404)
})

test("sync refuses a missing or wrong token without saying anything", async () => {
  for (const token of [null, "wrong", TOKEN + "x"]) {
    const res = await post({ since: 0 }, token)
    assert.equal(res.status, 401)
    assert.equal(await res.text(), "")
  }
  assert.equal((await fetch(`${base}/sync`, { headers: { authorization: `Bearer ${TOKEN}` } })).status, 405)
})

test("a bad request names its problem and stores nothing", async () => {
  const cases = [
    ["{", "not JSON"],
    [{ since: -1 }, "since"],
    [{ changes: [{ table: "prefs", row: {} }] }, "table"],
    [{ changes: [{ table: "tasks", row: { ...task(), notified_at: "x" } }] }, "notified_at is not a column"],
    [{ changes: [{ table: "tasks", row: { ...task(), title: null } }] }, "title is missing"],
    [{ changes: [{ table: "tasks", row: { ...task(), important: 1.5 } }] }, "whole number"],
    [{ changes: [{ table: "tasks", row: { ...task(), updated_at: "ontem" } }] }, "ISO time"],
    [{ changes: [{ table: "tasks", row: { ...task(), updated_at: "2026-12-17T10:00:00Z" } }] }, "ISO time"],
    [{ changes: [{ table: "tasks", row: { ...task(), title: "a\u0000b" } }] }, "NUL"],
    [{ changes: [{ table: "tasks", row: { ...task(), important: 3000000000 } }] }, "within"],
    [{ since: 1e21 }, "since"],
    [{ changes: Array.from({ length: MAX_CHANGES + 1 }, () => ({ table: "tasks", row: task() })) }, "at most"]
  ]
  for (const [body, fragment] of cases) {
    const res = await post(body)
    assert.equal(res.status, 400)
    assert.match((await res.json()).error, new RegExp(fragment))
  }
  const good = task()
  assert.equal((await post({ changes: [{ table: "tasks", row: good }, { table: "tasks", row: { ...task(), day: 5 } }] })).status, 400)
  assert.equal((await pool.query("SELECT 1 FROM tasks WHERE id = $1", [good.id])).rowCount, 0, "a batch with one bad row stores none")
})

test("a change sent by one computer reaches another, not back to the sender", async () => {
  const start = (await syncOk({ since: 0 })).rev
  const row = task({ title: "Pagar luz", important: 1 })
  const sent = await syncOk({ since: start, changes: [{ table: "tasks", row }] })
  assert.deepEqual(sent.changes, [], "the sender gets nothing back")
  const other = await syncOk({ since: start })
  assert.deepEqual(other.changes, [{ table: "tasks", row }])
  assert.deepEqual((await syncOk({ since: other.rev })).changes, [], "after the cursor, nothing again")
})

test("the most recent change wins, and the sender of an older one gets the winner", async () => {
  const row = task({ title: "v1" })
  const { rev } = await syncOk({ changes: [{ table: "tasks", row }] })
  const newer = { ...row, title: "v2", updated_at: "2026-12-17T11:00:00.000Z" }
  const current = (await syncOk({ since: rev, changes: [{ table: "tasks", row: newer }] })).rev
  const late = { ...row, title: "v0", updated_at: "2026-12-17T10:30:00.000Z" }
  // The sender already passed the winner's rev and still gets it back.
  const answer = await syncOk({ since: current, changes: [{ table: "tasks", row: late }] })
  assert.deepEqual(answer.changes, [{ table: "tasks", row: newer }], "the refused sender learns the stored row")
  const stored = (await pool.query("SELECT title, rev FROM tasks WHERE id = $1", [row.id])).rows[0]
  assert.equal(stored.title, "v2")
  await syncOk({ changes: [{ table: "tasks", row: newer }] })
  assert.equal((await pool.query("SELECT rev FROM tasks WHERE id = $1", [row.id])).rows[0].rev, stored.rev, "sending the same change again changes nothing")
})

test("a cursor past the server's last rev starts over", async () => {
  const row = task()
  const { rev } = await syncOk({ changes: [{ table: "tasks", row }] })
  const ahead = await syncOk({ since: rev + 5000 })
  assert.ok(ahead.changes.some((c) => c.row.id === row.id), "the computer gets the server's rows again")
  assert.equal(ahead.rev, rev)
})

test("a deletion travels like any change", async () => {
  const row = task()
  const { rev } = await syncOk({ changes: [{ table: "tasks", row }] })
  const gone = { ...row, deleted_at: "2026-12-17T12:00:00.000Z", updated_at: "2026-12-17T12:00:00.000Z" }
  await syncOk({ changes: [{ table: "tasks", row: gone }] })
  assert.deepEqual((await syncOk({ since: rev })).changes, [{ table: "tasks", row: gone }])
})

test("every table syncs with its own columns", async () => {
  const { rev } = await syncOk({ since: 0 })
  const stamp = "2026-12-17T10:00:00.000Z"
  const changes = [
    { table: "lists", row: { id: "l-1", name: "Contas", color: "red", position: 1, created_at: stamp, updated_at: stamp, deleted_at: null } },
    { table: "habits", row: { id: "h-1", title: "Água", icon: "water", mode: "goal", goal: 12, unit: "copos", step: 0.5, days: "0,1,2,3,4,5,6", position: 1, archived_at: null, created_day: "2026-12-01", created_at: stamp, times_since: stamp, updated_at: stamp, deleted_at: null } },
    { table: "habit_logs", row: { id: "h-1:2026-12-17", habit_id: "h-1", day: "2026-12-17", amount: 2.5, goal: 12, updated_at: stamp, deleted_at: null } },
    { table: "habit_times", row: { id: "h-1:09:00", habit_id: "h-1", time: "09:00", updated_at: stamp, deleted_at: null } }
  ]
  await syncOk({ changes })
  assert.deepEqual((await syncOk({ since: rev })).changes, changes)
})

test("a long history comes a page at a time", async () => {
  const { rev } = await syncOk({ since: 0 })
  const total = PAGE + 5
  for (let sent = 0; sent < total; sent += MAX_CHANGES) {
    const batch = Array.from({ length: Math.min(MAX_CHANGES, total - sent) }, () => ({ table: "tasks", row: task() }))
    await syncOk({ changes: batch })
  }
  const first = await syncOk({ since: rev })
  assert.equal(first.more, true)
  assert.equal(first.changes.length, PAGE)
  const second = await syncOk({ since: first.rev })
  assert.equal(second.more, false)
  assert.equal(second.changes.length, 5)
  assert.deepEqual((await syncOk({ since: second.rev })).changes, [])
})
