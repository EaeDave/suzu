// The tables the plugin syncs, as the plugin's SQLite holds them (tasks/TaskStore.js,
// version 10), minus what each computer keeps for itself (a task's notified_at,
// habit_notified, prefs). Every row has id, updated_at and deleted_at; the server
// adds rev, its own order of changes, so a computer asks for "what changed since
// rev N" without trusting any computer's clock.

// Column kinds: "text", "int", "real"; a trailing "!" means it cannot be null.
export const TABLES = {
  tasks: {
    title: "text!", day: "text!", important: "int!", done_at: "text", time: "text", repeat: "text",
    created_at: "text!", series_id: "text", wont_do: "int!", reminders: "text", list_id: "text", icon: "text"
  },
  lists: { name: "text!", color: "text!", position: "int!", created_at: "text!" },
  habits: {
    title: "text!", icon: "text", mode: "text!", goal: "real!", unit: "text!", step: "real!", days: "text!",
    position: "int!", archived_at: "text", created_day: "text!", created_at: "text!", times_since: "text"
  },
  habit_logs: { habit_id: "text!", day: "text!", amount: "real!", goal: "real!" },
  habit_times: { habit_id: "text!", time: "text!" }
}

const SQL_TYPES = { text: "TEXT", int: "INTEGER", real: "DOUBLE PRECISION" }

// The columns a row of `table` carries, in a fixed order: id, the table's own,
// updated_at, deleted_at.
export function columnsOf(table) {
  return ["id", ...Object.keys(TABLES[table]), "updated_at", "deleted_at"]
}

// Idempotent: runs on every start.
export async function migrate(pool) {
  const statements = ["CREATE SEQUENCE IF NOT EXISTS suzu_rev"]
  for (const [table, columns] of Object.entries(TABLES)) {
    const defs = Object.entries(columns).map(([name, kind]) => {
      const base = kind.replace("!", "")
      return `${name} ${SQL_TYPES[base]}${kind.endsWith("!") ? " NOT NULL" : ""}`
    })
    statements.push(`CREATE TABLE IF NOT EXISTS ${table} (id TEXT PRIMARY KEY, ${defs.join(", ")}, `
      + "updated_at TEXT NOT NULL, deleted_at TEXT, rev BIGINT NOT NULL)")
    statements.push(`CREATE INDEX IF NOT EXISTS ${table}_rev ON ${table} (rev)`)
  }
  for (const sql of statements) await pool.query(sql)
}
