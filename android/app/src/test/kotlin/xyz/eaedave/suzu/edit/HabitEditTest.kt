package xyz.eaedave.suzu.edit

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.data.HabitFields
import xyz.eaedave.suzu.data.StoreTest
import xyz.eaedave.suzu.ui.Sounds

// The habit sheet takes a record back as the panel's right-click menu does:
// a goal habit one step down (never below 0), a "once" habit undone; a typed
// amount must be a number from 0 to the goal limit, and its sound says up or down.
@RunWith(RobolectricTestRunner::class)
class HabitEditTest : StoreTest() {
  private val day = "2026-12-21"

  private fun habit(id: String) = db.habits.forDay(day).single { it.id == id }

  @Test
  fun aStepBackTakesOneRecordAway() {
    val water = db.habits.create(HabitFields("Beber água", "goal", (0..6).toList(), goal = 12.0, unit = "copos", step = 1.0), day)
    db.habits.add(water, day, 1.0)
    db.habits.add(water, day, 1.0)
    HabitEdit.stepBack(db, habit(water), day)
    expect(habit(water).amount == 1.0, "two copos less one: ${habit(water).amount}")
    HabitEdit.stepBack(db, habit(water), day)
    HabitEdit.stepBack(db, habit(water), day)
    expect(habit(water).amount == 0.0, "never below zero: ${habit(water).amount}")

    val pill = db.habits.create(HabitFields("Vitamina", "once", (0..6).toList()), day)
    db.habits.setAmount(pill, day, 1.0)
    HabitEdit.stepBack(db, habit(pill), day)
    expect(!habit(pill).done, "a once habit's step back undoes it")
  }

  @Test
  fun aTypedAmountIsANumberInRange() {
    expect(HabitEdit.parseAmount("5") == 5.0 && HabitEdit.parseAmount(" 2,5 ") == 2.5, "plain and comma decimals")
    expect(HabitEdit.parseAmount("") == null && HabitEdit.parseAmount("-1") == null && HabitEdit.parseAmount("abc") == null, "blank, negative, words")
    expect(HabitEdit.parseAmount("100001") == null, "over the goal limit")
    expect(HabitEdit.soundFor(5.0, 7.0) == Sounds.COMPLETE && HabitEdit.soundFor(5.0, 4.0) == Sounds.WONT_DO, "up and down sounds")
    expect(HabitEdit.soundFor(5.0, 5.0) == null, "the same amount plays nothing")
  }
}
