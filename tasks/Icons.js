.pragma library

// The icons a task can show before its title and in its reminder: Material
// Design glyphs from the JetBrainsMono Nerd Font that ships with Omarchy. A
// task stores the key, not the glyph, so this set can change without breaking
// old tasks (an unknown key reads as no icon). Rows of 8 by subject: food,
// health, home, money, work, going out.
var ICONS = [
  { key: "coffee", glyph: "\u{F0176}" },
  { key: "meal", glyph: "\u{F0A70}" },
  { key: "fruit", glyph: "\u{F025B}" },
  { key: "water", glyph: "\u{F01AB}" },
  { key: "bread", glyph: "\u{F0CEE}" },
  { key: "pizza", glyph: "\u{F0409}" },
  { key: "vegetable", glyph: "\u{F010F}" },
  { key: "wine", glyph: "\u{F0876}" },

  { key: "tooth", glyph: "\u{F08C3}" },
  { key: "pill", glyph: "\u{F0402}" },
  { key: "gym", glyph: "\u{F01E6}" },
  { key: "run", glyph: "\u{F070E}" },
  { key: "sleep", glyph: "\u{F02E3}" },
  { key: "shower", glyph: "\u{F09A0}" },
  { key: "health", glyph: "\u{F05F6}" },
  { key: "meditate", glyph: "\u{F117B}" },

  { key: "home", glyph: "\u{F02DC}" },
  { key: "clean", glyph: "\u{F00E2}" },
  { key: "laundry", glyph: "\u{F072A}" },
  { key: "clothes", glyph: "\u{F0A7B}" },
  { key: "plant", glyph: "\u{F0E66}" },
  { key: "light", glyph: "\u{F0336}" },
  { key: "water-bill", glyph: "\u{F058C}" },
  { key: "trash", glyph: "\u{F0A7A}" },

  { key: "cash", glyph: "\u{F0114}" },
  { key: "bill", glyph: "\u{F0449}" },
  { key: "bank", glyph: "\u{F0070}" },
  { key: "card", glyph: "\u{F019B}" },
  { key: "groceries", glyph: "\u{F0110}" },
  { key: "savings", glyph: "\u{F1679}" },
  { key: "internet", glyph: "\u{F05A9}" },
  { key: "phone", glyph: "\u{F011C}" },

  { key: "work", glyph: "\u{F00D6}" },
  { key: "computer", glyph: "\u{F0322}" },
  { key: "email", glyph: "\u{F01F0}" },
  { key: "call", glyph: "\u{F03F2}" },
  { key: "meeting", glyph: "\u{F0849}" },
  { key: "read", glyph: "\u{F14F7}" },
  { key: "study", glyph: "\u{F0474}" },
  { key: "write", glyph: "\u{F03EB}" },

  { key: "car", glyph: "\u{F010B}" },
  { key: "bus", glyph: "\u{F00E7}" },
  { key: "travel", glyph: "\u{F001D}" },
  { key: "fuel", glyph: "\u{F0298}" },
  { key: "music", glyph: "\u{F075A}" },
  { key: "game", glyph: "\u{F0297}" },
  { key: "gift", glyph: "\u{F02A1}" },
  { key: "pet", glyph: "\u{F03E9}" }
]

var COLUMNS = 8

function glyph(key) {
  for (var i = 0; i < ICONS.length; i++) if (ICONS[i].key === key) return ICONS[i].glyph
  return ""
}

function has(key) {
  return glyph(key) !== ""
}
