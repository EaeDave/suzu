.pragma library

// Holidays and commemorative dates for a day, from the rules in br.json
// (holidays/build/build.py documents the keys). Nothing here is per year: the
// rules give the dates of any year, so a new year needs no update.
// android/.../data/Holidays.kt is a one-to-one port: change both together.

var KIND = { f: "holiday", p: "optional", c: "commemorative" }
var STRENGTH = { holiday: 3, optional: 2, commemorative: 1 }
var REACH = { mine: 4, city: 3, state: 2, national: 1 }

function pad2(n) { return n < 10 ? "0" + n : String(n) }
function keyOf(y, m, d) { return y + "-" + pad2(m) + "-" + pad2(d) }

// Easter Sunday (Gregorian, anonymous algorithm) as [month, day].
function easter(year) {
  var a = year % 19, b = Math.floor(year / 100), c = year % 100
  var d = Math.floor(b / 4), e = b % 4, f = Math.floor((b + 8) / 25)
  var g = Math.floor((b - f + 1) / 3), h = (19 * a + b - d - g + 15) % 30
  var i = Math.floor(c / 4), k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7
  var m = Math.floor((a + 11 * h + 22 * l) / 451)
  return [Math.floor((h + l - 7 * m + 114) / 31), ((h + l - 7 * m + 114) % 31) + 1]
}

function shifted(year, month, day, days) {
  var t = new Date(Date.UTC(year, month - 1, day + days))
  return keyOf(t.getUTCFullYear(), t.getUTCMonth() + 1, t.getUTCDate())
}

// The nth (1-5, or -1 for the last) weekday (0 = Sunday) of a month; null when
// the month has no such day.
function nthWeekday(year, month, weekday, nth) {
  var days = new Date(Date.UTC(year, month, 0)).getUTCDate()
  if (nth > 0) {
    var first = new Date(Date.UTC(year, month - 1, 1)).getUTCDay()
    var day = 1 + (weekday - first + 7) % 7 + (nth - 1) * 7
    return day <= days ? keyOf(year, month, day) : null
  }
  var lastDay = new Date(Date.UTC(year, month - 1, days)).getUTCDay()
  return keyOf(year, month, days - (lastDay - weekday + 7) % 7)
}

// The day a rule falls on in a year, or null.
function dayOf(rule, year) {
  if ((rule.de && year < rule.de) || (rule.ate && year > rule.ate)) return null
  if (rule.ex && rule.ex.indexOf(year) >= 0) return null
  if (rule.y) return Number(rule.y.slice(0, 4)) === year ? rule.y : null
  if (rule.d) {
    var md = rule.d.split("-").map(Number)
    // 02-29 only in leap years.
    return new Date(Date.UTC(year, md[0] - 1, md[1])).getUTCMonth() === md[0] - 1 ? keyOf(year, md[0], md[1]) : null
  }
  if (rule.e !== undefined) {
    var e = easter(year)
    return shifted(year, e[0], e[1], rule.e)
  }
  if (rule.w) return nthWeekday(year, rule.w[0], rule.w[1], rule.w[2])
  return null
}

function plain(s) {
  return String(s).normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase()
}

// Two entries on one day name the same thing when one name holds the other
// ("Carnaval" and "Terça-feira de Carnaval"); the stronger kind, then the
// nearer scope, stays.
function sameThing(a, b) {
  var x = plain(a.name), y = plain(b.name)
  return x.indexOf(y) >= 0 || y.indexOf(x) >= 0
}

function better(a, b) {
  if (STRENGTH[a.kind] !== STRENGTH[b.kind]) return STRENGTH[a.kind] > STRENGTH[b.kind]
  return REACH[a.scope] > REACH[b.scope]
}

function entryOf(rule, scope) {
  return { name: rule.n, kind: KIND[rule.t], scope: scope, law: rule.lei || "", url: rule.url || "",
    period: rule.h || "", marked: rule.t !== "c" || rule.m === 1 }
}

// Years already worked out for the current options (the calendar shows days
// of two years around New Year).
var cache = { key: "", years: {} }

// Every entry of a year, by day key, sorted strongest first.
// options: { uf, city (IBGE code as text), commemorative (bool), custom: [{ day, name, yearly }] }
function yearOf(data, year, options) {
  var custom = options.custom || []
  var key = [options.uf || "", options.city || "", options.commemorative ? 1 : 0, JSON.stringify(custom)].join("|")
  if (cache.key !== key) cache = { key: key, years: {} }
  if (cache.years[year]) return cache.years[year]
  var days = {}
  function add(day, entry) {
    if (!day) return
    if (entry.kind === "commemorative" && !options.commemorative) return
    var list = days[day] || (days[day] = [])
    for (var i = 0; i < list.length; i++) {
      if (sameThing(list[i], entry)) {
        if (better(entry, list[i])) list[i] = entry
        return
      }
    }
    list.push(entry)
  }
  function addRules(rules, scope) {
    for (var i = 0; rules && i < rules.length; i++) add(dayOf(rules[i], year), entryOf(rules[i], scope))
  }
  if (data) {
    addRules(data.nacional, "national")
    if (options.uf) addRules(data.estados[options.uf], "state")
    if (options.city) addRules(data.cidades[options.city], "city")
  }
  for (var i = 0; i < custom.length; i++) {
    var c = custom[i]
    var day = c.yearly ? dayOf({ d: c.day.slice(5) }, year) : (Number(c.day.slice(0, 4)) === year ? c.day : null)
    add(day, { name: c.name, kind: "holiday", scope: "mine", law: "", url: "", period: "", marked: true })
  }
  for (var d in days) days[d].sort(function(a, b) { return better(a, b) ? -1 : better(b, a) ? 1 : 0 })
  cache.years[year] = days
  return days
}

// The entries of one day ("YYYY-MM-DD"), strongest first.
function entriesOn(data, dayKey, options) {
  return yearOf(data, Number(dayKey.slice(0, 4)), options)[dayKey] || []
}

// What the calendar draws on a day: "holiday" (filled dot, bold number),
// "ring" (an optional day off or a marked commemorative date) or "".
function markOf(entries) {
  var ring = false
  for (var i = 0; i < entries.length; i++) {
    if (entries[i].kind === "holiday") return "holiday"
    if (entries[i].marked) ring = true
  }
  return ring ? "ring" : ""
}

// The towns of a state, [code, name], in name order (br.json keeps them so).
function townsOf(data, uf) {
  var out = []
  for (var i = 0; data && i < data.municipios.length; i++) {
    var t = data.municipios[i]
    if (t[2] === uf) out.push([String(t[0]), t[1]])
  }
  return out
}

var STATES = ["AC", "AL", "AM", "AP", "BA", "CE", "DF", "ES", "GO", "MA", "MG", "MS", "MT", "PA", "PB", "PE", "PI", "PR",
  "RJ", "RN", "RO", "RR", "RS", "SC", "SE", "SP", "TO"]
