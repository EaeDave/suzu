import { createHash, timingSafeEqual } from "node:crypto"
import { BadRequest, parseRequest, sync } from "./sync.js"

// The HTTP side: GET /health for the host's health check, POST /sync for the
// plugin, everything else 404. Only a request carrying the token gets past
// /health.

const MAX_BODY = 5 * 1024 * 1024

function digest(text) {
  return createHash("sha256").update(text).digest()
}

// Compares digests so neither the content nor the length of the token leaks
// through timing.
function authorized(header, tokenDigest) {
  const match = /^Bearer (.+)$/.exec(header || "")
  return match !== null && timingSafeEqual(digest(match[1]), tokenDigest)
}

function send(res, status, body) {
  const text = body === undefined ? "" : JSON.stringify(body)
  res.writeHead(status, { "content-type": "application/json", "content-length": Buffer.byteLength(text) })
  res.end(text)
}

function readJson(req) {
  return new Promise((resolve, reject) => {
    let size = 0
    const chunks = []
    req.on("data", (chunk) => {
      size += chunk.length
      if (size > MAX_BODY) {
        reject(new BadRequest(`body is over ${MAX_BODY} bytes, expected smaller batches`))
        req.destroy()
        return
      }
      chunks.push(chunk)
    })
    req.on("end", () => {
      try { resolve(JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}")) } catch { reject(new BadRequest("body is not JSON")) }
    })
    req.on("error", reject)
  })
}

export function createHandler({ pool, token, log = console }) {
  if (!token) throw new Error("SUZU_TOKEN is empty, expected the token the plugin sends")
  const tokenDigest = digest(token)
  return async (req, res) => {
    try {
      const path = new URL(req.url, "http://suzu").pathname
      if (req.method === "GET" && path === "/health") {
        await pool.query("SELECT 1")
        return send(res, 200, { ok: true })
      }
      if (path !== "/sync") return send(res, 404, { error: "not found" })
      if (!authorized(req.headers.authorization, tokenDigest)) return send(res, 401)
      if (req.method !== "POST") return send(res, 405, { error: "use POST" })
      const request = parseRequest(await readJson(req))
      return send(res, 200, await sync(pool, request))
    } catch (error) {
      if (error instanceof BadRequest) return send(res, 400, { error: error.message })
      log.error("suzu-server:", error)
      return send(res, 500, { error: "internal error" })
    }
  }
}
