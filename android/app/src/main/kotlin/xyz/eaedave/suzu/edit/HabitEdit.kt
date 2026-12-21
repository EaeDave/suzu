package xyz.eaedave.suzu.edit

import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.HabitStore
import xyz.eaedave.suzu.ui.Sounds

/** The habit sheet's rules, as the panel's habit menu (habits/HabitSection.qml) has them. */
internal object HabitEdit {
  /** One step back: a "once" habit undone, a goal habit one step down (the store keeps it at 0 or more). */
  fun stepBack(db: Db, habit: Habit, day: String) {
    if (habit.mode == "once") db.habits.setAmount(habit.id, day, 0.0) else db.habits.add(habit.id, day, -habit.step)
  }

  /** "5" or "5,5" as typed; null for anything else, or outside 0 to MAX_GOAL (applyAmount). */
  fun parseAmount(text: String): Double? {
    val value = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
    return value.takeIf { it.isFinite() && it >= 0 && it <= HabitStore.MAX_GOAL }
  }

  /** Up plays complete, down Won't Do's sound, the same amount none. */
  fun soundFor(before: Double, after: Double): Int? = when {
    after > before -> Sounds.COMPLETE
    after < before -> Sounds.WONT_DO
    else -> null
  }

  fun amountText(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

  /** "5/12 copos". */
  fun progressText(habit: Habit): String =
    amountText(habit.amount) + "/" + amountText(habit.goal) + (if (habit.unit != "") " ${habit.unit}" else "")

  /** "−1 copo", the panel's menu row. */
  fun stepBackText(habit: Habit): String = "\u2212" + amountText(habit.step) + (if (habit.unit != "") " ${habit.unit}" else "")
}
