package xyz.eaedave.suzu.data

/**
 * The icons a task or habit can show (tasks/Icons.js): Material Design glyphs of
 * the JetBrainsMono Nerd Font. Rows store the key; an unknown key reads as no icon.
 */
object Icons {
  val ICONS: List<Pair<String, String>> = listOf(
    "coffee" to String(Character.toChars(0xF0176)),
    "meal" to String(Character.toChars(0xF0A70)),
    "fruit" to String(Character.toChars(0xF025B)),
    "water" to String(Character.toChars(0xF01AB)),
    "bread" to String(Character.toChars(0xF0CEE)),
    "pizza" to String(Character.toChars(0xF0409)),
    "vegetable" to String(Character.toChars(0xF010F)),
    "wine" to String(Character.toChars(0xF0876)),
    "tooth" to String(Character.toChars(0xF08C3)),
    "pill" to String(Character.toChars(0xF0402)),
    "gym" to String(Character.toChars(0xF01E6)),
    "run" to String(Character.toChars(0xF070E)),
    "sleep" to String(Character.toChars(0xF02E3)),
    "shower" to String(Character.toChars(0xF09A0)),
    "health" to String(Character.toChars(0xF05F6)),
    "meditate" to String(Character.toChars(0xF117B)),
    "home" to String(Character.toChars(0xF02DC)),
    "clean" to String(Character.toChars(0xF00E2)),
    "laundry" to String(Character.toChars(0xF072A)),
    "clothes" to String(Character.toChars(0xF0A7B)),
    "plant" to String(Character.toChars(0xF0E66)),
    "light" to String(Character.toChars(0xF0336)),
    "water-bill" to String(Character.toChars(0xF058C)),
    "trash" to String(Character.toChars(0xF0A7A)),
    "cash" to String(Character.toChars(0xF0114)),
    "bill" to String(Character.toChars(0xF0449)),
    "bank" to String(Character.toChars(0xF0070)),
    "card" to String(Character.toChars(0xF019B)),
    "groceries" to String(Character.toChars(0xF0110)),
    "savings" to String(Character.toChars(0xF1679)),
    "internet" to String(Character.toChars(0xF05A9)),
    "phone" to String(Character.toChars(0xF011C)),
    "work" to String(Character.toChars(0xF00D6)),
    "computer" to String(Character.toChars(0xF0322)),
    "email" to String(Character.toChars(0xF01F0)),
    "call" to String(Character.toChars(0xF03F2)),
    "meeting" to String(Character.toChars(0xF0849)),
    "read" to String(Character.toChars(0xF14F7)),
    "study" to String(Character.toChars(0xF0474)),
    "write" to String(Character.toChars(0xF03EB)),
    "car" to String(Character.toChars(0xF010B)),
    "bus" to String(Character.toChars(0xF00E7)),
    "travel" to String(Character.toChars(0xF001D)),
    "fuel" to String(Character.toChars(0xF0298)),
    "music" to String(Character.toChars(0xF075A)),
    "game" to String(Character.toChars(0xF0297)),
    "gift" to String(Character.toChars(0xF02A1)),
    "pet" to String(Character.toChars(0xF03E9)),
  )

  const val COLUMNS = 8

  private val byKey = ICONS.toMap()

  fun glyph(key: String?): String = byKey[key] ?: ""

  fun has(key: String?): Boolean = key != null && key in byKey
}
