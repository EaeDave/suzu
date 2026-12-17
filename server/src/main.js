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
await migrate(pool)
const handler = createHandler({ pool, token: process.env.SUZU_TOKEN })
const port = Number(process.env.PORT || 3000)
createServer(handler).listen(port, () => console.log(`suzu-server: listening on ${port}`))
