import { createServer } from "node:http"
import pg from "pg"
import { createHandler } from "./app.js"
import { migrate } from "./schema.js"

const url = process.env.DATABASE_URL
if (!url) {
  console.error("suzu-server: DATABASE_URL is empty, expected the Postgres URL")
  process.exit(1)
}
const pool = new pg.Pool({ connectionString: url, max: 5 })
// An idle connection dropped by Postgres (a restart) must not kill the server;
// the pool opens a new one on the next request.
pool.on("error", (error) => console.error("suzu-server: idle database connection lost:", error.message))
await migrate(pool)
const handler = createHandler({ pool, token: process.env.SUZU_TOKEN })
const port = Number(process.env.PORT || 3000)
const server = createServer(handler).listen(port, () => console.log(`suzu-server: listening on ${port}`))
// Docker stops with SIGTERM; node as PID 1 would ignore it until the kill.
for (const signal of ["SIGTERM", "SIGINT"])
  process.on(signal, () => server.close(() => pool.end().then(() => process.exit(0))))
