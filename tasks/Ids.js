.pragma library

// Row ids are random UUIDs (version 4), so rows made on two computers never
// clash when they sync. QML has no crypto.randomUUID.

var PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
var HEX = "0123456789abcdef"

function newId() {
  var out = ""
  for (var i = 0; i < 36; i++) {
    if (i === 8 || i === 13 || i === 18 || i === 23) out += "-"
    else if (i === 14) out += "4"
    else if (i === 19) out += HEX[8 + Math.floor(Math.random() * 4)]
    else out += HEX[Math.floor(Math.random() * 16)]
  }
  return out
}

// `what` names the row in the error ("task", "list", "habit").
function check(id, what) {
  var text = String(id)
  if (!PATTERN.test(text)) throw new Error(what + " id is " + JSON.stringify(id) + ", expected a UUID")
  return text
}
