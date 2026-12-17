import { TABLES, columnsOf } from "./schema.js"

// One sync: a computer sends what changed on it and the last rev it has; the
// server keeps each row only when it is newer than the one it holds (the most
// recent change wins), then answers with every row past that rev the request
// did not just write, plus the stored version of each row it refused, so the
// sender drops its losing copy. Syncs run one at a time (an advisory lock), so
// a rev handed out is committed before anyone can read past it.

export const MAX_CHANGES = 1000
export const PAGE = 2000
const MAX_TEXT = 4000
const MAX_ID = 100
const MAX_INT = 2147483647 // Postgres INTEGER
// Exactly what the plugin's toISOString() writes: stamps are compared as text,
// so one format keeps "later" meaning later.
const STAMP = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/
const LOCK = 7700726 // any constant shared by every sync

export class BadRequest extends Error {}

function checkValue(where, kind, value) {
  const base = kind.replace("!", "")
  if (value === null || value === undefined) {
    if (kind.endsWith("!")) throw new BadRequest(`${where} is missing, expected ${base}`)
    return null
  }
  if (base === "text") {
    if (typeof value !== "string") throw new BadRequest(`${where} is ${JSON.stringify(value)}, expected text`)
    if (value.length > MAX_TEXT) throw new BadRequest(`${where} has ${value.length} characters, expected at most ${MAX_TEXT}`)
    if (value.includes("\u0000")) throw new BadRequest(`${where} has a NUL character, which Postgres text cannot hold`)
    return value
  }
  if (typeof value !== "number" || !Number.isFinite(value)) throw new BadRequest(`${where} is ${JSON.stringify(value)}, expected a number`)
  if (base === "int" && (!Number.isInteger(value) || Math.abs(value) > MAX_INT)) throw new BadRequest(`${where} is ${value}, expected a whole number within ±${MAX_INT}`)
  return value
}

// Turns the request body into checked rows, or throws BadRequest naming the
// first problem.
export function parseRequest(body) {
  if (!body || typeof body !== "object" || Array.isArray(body)) throw new BadRequest("body is not an object, expected { since, changes }")
  const since = body.since === undefined ? 0 : body.since
  if (!Number.isSafeInteger(since) || since < 0) throw new BadRequest(`since is ${JSON.stringify(body.since)}, expected a rev (whole number from 0)`)
  const changes = body.changes === undefined ? [] : body.changes
  if (!Array.isArray(changes)) throw new BadRequest("changes is not a list, expected [{ table, row }]")
  if (changes.length > MAX_CHANGES) throw new BadRequest(`changes has ${changes.length} rows, expected at most ${MAX_CHANGES} per sync`)
  const rows = changes.map((change, i) => {
    const table = change && change.table
    if (!Object.hasOwn(TABLES, table)) throw new BadRequest(`changes[${i}].table is ${JSON.stringify(table)}, expected one of ${Object.keys(TABLES).join(", ")}`)
    const row = change.row
    if (!row || typeof row !== "object" || Array.isArray(row)) throw new BadRequest(`changes[${i}].row is not an object`)
    const allowed = columnsOf(table)
    for (const key of Object.keys(row))
      if (!allowed.includes(key)) throw new BadRequest(`changes[${i}].row.${key} is not a column of ${table}`)
    const where = (name) => `changes[${i}].${table}.${name}`
    const values = {}
    for (const [name, kind] of Object.entries(TABLES[table])) values[name] = checkValue(where(name), kind, row[name])
    values.id = checkValue(where("id"), "text!", row.id)
    if (values.id.length === 0 || values.id.length > MAX_ID) throw new BadRequest(`${where("id")} has ${values.id.length} characters, expected 1 to ${MAX_ID}`)
    for (const name of ["updated_at", "deleted_at"]) {
      values[name] = checkValue(where(name), name === "updated_at" ? "text!" : "text", row[name])
      if (values[name] !== null && !STAMP.test(values[name])) throw new BadRequest(`${where(name)} is ${JSON.stringify(values[name])}, expected an ISO time in UTC`)
    }
    return { table, values }
  })
  return { since, rows }
}

async function applyRow(client, { table, values }) {
  const columns = columnsOf(table)
  const params = columns.map((name) => values[name])
  const marks = columns.map((_, i) => `$${i + 1}`)
  const updates = columns.filter((name) => name !== "id").map((name) => `${name} = excluded.${name}`)
  // The newer change wins; on a tie the stored row stays, so a repeated send
  // changes nothing.
  const result = await client.query(
    `INSERT INTO ${table} (${columns.join(", ")}, rev) VALUES (${marks.join(", ")}, nextval('suzu_rev')) `
      + `ON CONFLICT (id) DO UPDATE SET ${updates.join(", ")}, rev = nextval('suzu_rev') WHERE ${table}.updated_at < excluded.updated_at `
      + "RETURNING rev",
    params)
  return result.rowCount > 0 ? Number(result.rows[0].rev) : null
}

function rowJson(table) {
  return `json_build_object(${columnsOf(table).map((name) => `'${name}', ${name}`).join(", ")})`
}

// Rows past `since`, oldest change first, a page at a time; `skip` holds the
// "table:id:rev" this request wrote, which the sender already has.
async function changesSince(client, since, skip) {
  const parts = Object.keys(TABLES).map((table) => `SELECT '${table}' AS tbl, rev, ${rowJson(table)} AS row FROM ${table} WHERE rev > $1`)
  const result = await client.query(`${parts.join(" UNION ALL ")} ORDER BY rev LIMIT ${PAGE + 1}`, [since])
  const more = result.rows.length > PAGE
  const page = more ? result.rows.slice(0, PAGE) : result.rows
  const changes = page
    .filter((r) => !skip.has(`${r.tbl}:${r.row.id}:${r.rev}`))
    .map((r) => ({ table: r.tbl, row: r.row }))
  const last = page.length > 0 ? Number(page[page.length - 1].rev) : since
  return { changes, more, last }
}

// The stored rows that beat what the sender sent.
async function winners(client, refused) {
  const out = []
  for (const table of Object.keys(TABLES)) {
    const ids = refused.filter((r) => r.table === table).map((r) => r.values.id)
    if (ids.length === 0) continue
    const result = await client.query(`SELECT ${rowJson(table)} AS row FROM ${table} WHERE id = ANY($1)`, [ids])
    for (const r of result.rows) out.push({ table, row: r.row })
  }
  return out
}

// Returns { rev, more, changes }: rev is the cursor to send next time; more
// says another page waits (send again with that rev).
export async function sync(pool, request) {
  const client = await pool.connect()
  try {
    await client.query("BEGIN")
    await client.query("SELECT pg_advisory_xact_lock($1)", [LOCK])
    // A cursor past the last rev handed out (the database was recreated or
    // restored) starts over, so the computer gets everything the server has.
    const seq = (await client.query("SELECT last_value, is_called FROM suzu_rev")).rows[0]
    const lastRev = seq.is_called ? Number(seq.last_value) : 0
    const since = request.since > lastRev ? 0 : request.since
    const skip = new Set()
    const refused = []
    for (const row of request.rows) {
      const rev = await applyRow(client, row)
      if (rev !== null) skip.add(`${row.table}:${row.values.id}:${rev}`)
      else refused.push(row)
    }
    const page = await changesSince(client, since, skip)
    const listed = new Set(page.changes.map((c) => `${c.table}:${c.row.id}`))
    for (const winner of await winners(client, refused))
      if (!listed.has(`${winner.table}:${winner.row.id}`)) page.changes.push(winner)
    let rev = page.last
    if (!page.more) {
      const after = (await client.query("SELECT last_value, is_called FROM suzu_rev")).rows[0]
      rev = after.is_called ? Math.max(Number(after.last_value), page.last) : page.last
    }
    await client.query("COMMIT")
    return { rev, more: page.more, changes: page.changes }
  } catch (error) {
    await client.query("ROLLBACK").catch(() => {})
    throw error
  } finally {
    client.release()
  }
}
