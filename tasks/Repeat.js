.pragma library

// Repeat rules, stored as text on the task:
//   "daily", "weekdays", "weekly:2,4" (0 = Sunday), "monthly:31", "yearly:02-29".
// Monthly and yearly keep the day they were set on, so a task on the 31st
// falls on the last day of a short month and comes back to the 31st after it;
// Feb 29 falls on Feb 28 outside leap years.
// Dates are "YYYY-MM-DD" keys; the math runs in UTC so DST never shifts a day.

var KINDS = ["daily", "weekdays", "weekly", "monthly", "yearly"]

function pad2(n) {
  return (n < 10 ? "0" : "") + n
}

function toUtc(key) {
  var parts = String(key).split("-")
  return new Date(Date.UTC(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2])))
}

function keyOf(date) {
  return date.getUTCFullYear() + "-" + pad2(date.getUTCMonth() + 1) + "-" + pad2(date.getUTCDate())
}

function addDays(key, days) {
  var date = toUtc(key)
  date.setUTCDate(date.getUTCDate() + days)
  return keyOf(date)
}

function daysInMonth(year, month) {
  return new Date(Date.UTC(year, month + 1, 0)).getUTCDate()
}

function invalid(rule, expected) {
  return new Error("repeat rule is " + JSON.stringify(rule) + ", expected " + expected)
}

// { kind, weekdays: [0-6], day: 1-31, month: 0-11 }; throws on anything else.
function parse(rule) {
  var text = String(rule)
  var colon = text.indexOf(":")
  var kind = colon === -1 ? text : text.slice(0, colon)
  var arg = colon === -1 ? "" : text.slice(colon + 1)
  if (kind === "daily" || kind === "weekdays") {
    if (arg !== "") throw invalid(rule, kind)
    return { kind: kind }
  }
  if (kind === "weekly") {
    var days = arg.split(",").map(Number)
    var valid = /^[0-6](,[0-6])*$/.test(arg) && days.every(function(d, i) { return days.indexOf(d) === i })
    if (!valid) throw invalid(rule, "weekly:<distinct weekdays 0-6, comma separated>")
    return { kind: kind, weekdays: days.sort() }
  }
  if (kind === "monthly") {
    var day = Number(arg)
    if (!(day >= 1 && day <= 31) || Math.floor(day) !== day) throw invalid(rule, "monthly:<day 1-31>")
    return { kind: kind, day: day }
  }
  if (kind === "yearly") {
    var match = /^(\d{2})-(\d{2})$/.exec(arg)
    var month = match ? Number(match[1]) - 1 : -1
    var dom = match ? Number(match[2]) : 0
    if (!match || month < 0 || month > 11 || dom < 1 || dom > daysInMonth(2024, month)) throw invalid(rule, "yearly:<MM-DD>")
    return { kind: kind, month: month, day: dom }
  }
  throw invalid(rule, "one of " + KINDS.join(", "))
}

// The rule for a kind chosen in the menu, anchored on the task's day.
function ruleFor(kind, dayKey, weekdays) {
  var date = toUtc(dayKey)
  if (kind === "weekly") return "weekly:" + weekdays.slice().sort().join(",")
  if (kind === "monthly") return "monthly:" + date.getUTCDate()
  if (kind === "yearly") return "yearly:" + pad2(date.getUTCMonth() + 1) + "-" + pad2(date.getUTCDate())
  parse(kind)
  return kind
}

function occursOn(key, rule) {
  var r = typeof rule === "string" ? parse(rule) : rule
  var date = toUtc(key)
  var weekday = date.getUTCDay()
  if (r.kind === "daily") return true
  if (r.kind === "weekdays") return weekday >= 1 && weekday <= 5
  if (r.kind === "weekly") return r.weekdays.indexOf(weekday) !== -1
  var lastDay = daysInMonth(date.getUTCFullYear(), date.getUTCMonth())
  if (r.kind === "monthly") return date.getUTCDate() === Math.min(r.day, lastDay)
  return date.getUTCMonth() === r.month && date.getUTCDate() === Math.min(r.day, lastDay)
}

// The first day after `key` the rule falls on. A year of days covers every
// rule, yearly included, since each one falls at least once a year.
function nextDate(key, rule) {
  var r = parse(rule)
  var cursor = key
  for (var i = 0; i < 366; i++) {
    cursor = addDays(cursor, 1)
    if (occursOn(cursor, r)) return cursor
  }
  throw invalid(rule, "a rule that falls at least once a year")
}
