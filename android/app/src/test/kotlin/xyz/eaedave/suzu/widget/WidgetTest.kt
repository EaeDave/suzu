package xyz.eaedave.suzu.widget

import android.app.Activity
import android.content.Context
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedVectorDrawable
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.testing.unit.hasRunCallbackClickAction
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.appwidget.testing.unit.GlanceAppWidgetUnitTest
import androidx.glance.testing.GlanceNodeMatcher
import androidx.glance.testing.unit.MappedNode
import androidx.glance.testing.unit.hasText
import androidx.glance.text.EmittableText
import androidx.glance.text.TextDecoration
import androidx.glance.unit.ColorProvider
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.HabitFields
import xyz.eaedave.suzu.data.StoreTest
import xyz.eaedave.suzu.data.Task
import xyz.eaedave.suzu.ui.Sounds
import xyz.eaedave.suzu.ui.SuzuColors

/** The widget drawn from a real (in-memory) database, as the phone would show it. */
@RunWith(RobolectricTestRunner::class)
class WidgetTest : StoreTest() {
  private val today = LocalDate.parse("2026-12-19")

  private fun load(p: MutablePreferences = mutablePreferencesOf(), on: LocalDate = today) = WidgetData.load(db, p, on)

  private fun render(data: WidgetData, big: Boolean = true, checks: GlanceAppWidgetUnitTest.() -> Unit) = runGlanceAppWidgetUnitTest {
    setContext(ApplicationProvider.getApplicationContext<Context>())
    setAppWidgetSize(DpSize(400.dp, 800.dp))
    provideComposable { WidgetContent(data, big) }
    checks()
  }

  private fun struck(text: String, yes: Boolean = true) = GlanceNodeMatcher<MappedNode>("'$text' struck: $yes") { node ->
    val emittable = node.value.emittable
    emittable is EmittableText && emittable.text == text && (emittable.style?.textDecoration == TextDecoration.LineThrough) == yes
  }

  /** A task's box as the launcher inflates it. */
  private fun box(task: Task): CheckBox {
    val context = ApplicationProvider.getApplicationContext<Context>()
    return taskBox(context, task).apply(context, FrameLayout(context)) as CheckBox
  }

  private fun habit(title: String) = db.habits.create(HabitFields(title, "goal", (0..6).toList(), goal = 12.0, unit = "copos", step = 1.0), today.toString())

  @Test
  fun boxDrawsItsCheckOnlyWhenTapped() {
    val id = db.tasks.create("Academia", today.toString())
    // On a screen, as the launcher has it: a view just put there shows its state at once.
    fun onScreen(task: Task) = box(task).also { Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(it) }
    val open = onScreen(db.tasks.find(id))
    // The box shows the animated check only on its way there.
    fun drawing(box: CheckBox) = box.buttonDrawable!!.current is Animatable
    assertFalse("an open box stands still", drawing(open))
    open.isChecked = true
    assertTrue("a tap draws the check", drawing(open))
    db.tasks.setDone(id, true)
    val done = onScreen(db.tasks.find(id))
    assertTrue(done.isChecked)
    assertFalse("a widget redrawn with it done just shows it", drawing(done))
    done.isChecked = false
    assertFalse("unchecking just shows", drawing(done))
  }

  /** What rang and nobody saw: its row lights up and the bell rings in the mark's place. */
  @Test
  fun whatWaitsRingsAndLightsUp() {
    val id = db.tasks.create("Revisar o contrato", today.toString(), time = "15:00", reminders = listOf(0))
    db.tasks.create("Ligar para o banco", today.toString(), time = "16:00", reminders = listOf(0))
    fun colored(text: String, color: Color) = GlanceNodeMatcher<MappedNode>("'$text' in $color") { node ->
      val emittable = node.value.emittable
      emittable is EmittableText && emittable.text == text && emittable.style?.color == ColorProvider(color)
    }
    render(load().copy(waiting = setOf(id))) {
      onNode(colored("Revisar o contrato", SuzuColors.accent)).assertExists()
      onNode(colored("15:00", SuzuColors.accent)).assertExists()
      onNode(colored("Ligar para o banco", SuzuColors.foreground)).assertExists()
    }
    val context = ApplicationProvider.getApplicationContext<Context>()
    fun title(ringing: Boolean) = titleViews(context, 7, today, ringing).apply(context, FrameLayout(context))
    fun View.shows(id: Int) = findViewById<View>(id).visibility == View.VISIBLE
    expect(title(true).let { it.shows(R.id.bell) && !it.shows(R.id.mark) }, "the bell rings in the mark's place")
    expect(title(false).let { !it.shows(R.id.bell) && it.shows(R.id.mark) }, "and once seen the mark is back")
    expect(title(true).findViewById<ProgressBar>(R.id.bell).indeterminateDrawable is AnimatedVectorDrawable, "drawn by itself, as the launcher runs no code of ours")
  }

  @Test
  fun overdueShowsOnlyOnToday() {
    db.tasks.create("Pagar a conta de luz", "2026-12-18")
    db.tasks.create("Café da tarde", today.toString())
    render(load()) {
      onNode(hasText("OVERDUE")).assertExists()
      onNode(hasText("Pagar a conta de luz")).assertExists()
      onNode(hasText("due Dec 18")).assertExists()
      onNode(hasText("TODAY")).assertExists()
    }
    val tomorrow = mutablePreferencesOf().also { WidgetState.selectDay(it, today.plusDays(1), today) }
    render(load(tomorrow)) {
      onNode(hasText("OVERDUE")).assertDoesNotExist()
      onNode(hasText("Pagar a conta de luz")).assertDoesNotExist()
      onNode(hasText("TODAY")).assertDoesNotExist()
      onNode(hasText("Nothing on this day")).assertExists()
    }
  }

  @Test
  fun listFilterHidesHabitsAndOtherLists() {
    val bills = db.lists.create("Contas a pagar", "red")
    val routine = db.lists.create("Rotina", "magenta")
    db.tasks.create("Pagar internet", today.toString(), listId = bills)
    db.tasks.create("Jantar", today.toString(), listId = routine)
    db.tasks.create("Escovar os dentes", "2026-12-20", listId = routine)
    habit("Beber água")

    render(load()) {
      onNode(hasText("Beber água")).assertExists()
      onNode(hasText("Jantar")).assertExists()
    }
    val p = mutablePreferencesOf().also { WidgetState.chooseList(it, bills) }
    val filtered = load(p)
    expect(filtered.marks.keys == setOf(today.toString()) && filtered.marks.values.all { m -> m.lists.all { it == bills } }, "dots: only the list's: ${filtered.marks}")
    render(filtered) {
      onNode(hasText("Pagar internet")).assertExists()
      onNode(hasText("Jantar")).assertDoesNotExist()
      onNode(hasText("Beber água")).assertDoesNotExist()
      onNode(hasText("HABITS")).assertDoesNotExist()
      // The chip names the list.
      onNode(hasText("Contas a pagar")).assertExists()
    }
    // A filtered list deleted elsewhere reads as every list.
    db.lists.remove(bills)
    expect(load(p).filter == null && load(p).habits.isNotEmpty(), "a gone list drops the filter")
  }

  @Test
  fun doneIsStruckAndCounted() {
    val coffee = db.tasks.create("Café da tarde", today.toString())
    val dinner = db.tasks.create("Jantar", today.toString())
    val skipped = db.tasks.create("Academia", today.toString())
    db.tasks.setDone(coffee, true)
    db.tasks.setWontDo(skipped)

    val data = load()
    expect(data.completed.size == 2, "Completed holds the done and the Won't Do")
    render(data) {
      // Won't Do counts on neither side.
      onNode(hasText("1/2")).assertExists()
      onNode(hasText("COMPLETED")).assertExists()
      // Completed starts folded.
      onNode(hasText("Café da tarde")).assertDoesNotExist()
    }
    // An open task's box is unchecked: a tap checks it, which TapActivity writes as done (TapActivityTest).
    val dinnerBox = box(data.tasks.open.single { it.id == dinner })
    expect(!dinnerBox.isChecked && dinnerBox.contentDescription == "Jantar", "Jantar's box starts unchecked, named by its title")
    val open = mutablePreferencesOf().also { WidgetState.toggle(it, WidgetKeys.COMPLETED_OPEN) }
    render(load(open)) {
      onNode(struck("Café da tarde")).assertExists()
      onNode(struck("Academia", yes = false)).assertExists()
      onNode(struck("Jantar", yes = false)).assertExists()
    }
    expect(box(data.completed.single { it.id == coffee }).isChecked, "a done task's box is checked, so a tap reopens it")
    db.tasks.setDone(coffee, false)
    render(load(open)) {
      onNode(hasText("0/2")).assertExists()
      onNode(struck("Café da tarde", yes = false)).assertExists()
    }
  }

  @Test
  fun pickerOpensInPlaceOfTheDay() {
    val bills = db.lists.create("Contas a pagar", "red")
    db.tasks.create("Pagar internet", today.toString(), listId = bills)
    db.tasks.create("Pagar luz", "2026-12-28", listId = bills)
    val p = mutablePreferencesOf()
    WidgetState.togglePicker(p)
    render(load(p)) {
      onNode(hasText("LISTS")).assertExists()
      onNode(hasText("Add task")).assertDoesNotExist()
      onNode(hasRunCallbackClickAction<StateAction>(actionParametersOf(Params.OP to StateAction.LIST, Params.ARG to bills))).assertExists()
    }
    // The small widget has no calendar, so no picker either.
    render(load(p), big = false) { onNode(hasText("Add task")).assertExists() }
    WidgetState.chooseList(p, bills)
    expect(p[WidgetKeys.PICKER] == false && p[WidgetKeys.FILTER] == bills, "choosing closes the picker and filters")
    render(load(p)) {
      onNode(hasText("LISTS")).assertDoesNotExist()
      onNode(hasText("Add task")).assertExists()
      onNode(hasRunCallbackClickAction<StateAction>(actionParametersOf(Params.OP to StateAction.PICKER))).assertExists()
    }
    WidgetState.chooseList(p, null)
    expect(p[WidgetKeys.FILTER] == null, "All tasks clears the filter")
  }

  @Test
  fun tappingADayShowsItBelow() {
    db.tasks.create("Escovar os dentes", "2026-12-20")
    render(load()) {
      // The selected day's own button ignores taps (already checked), so its cell takes them.
      onNode(hasRunCallbackClickAction<StateAction>(actionParametersOf(Params.OP to StateAction.DAY, Params.ARG to "2026-12-19"))).assertExists()
      onNode(hasRunCallbackClickAction<StateAction>(actionParametersOf(Params.OP to StateAction.DAY, Params.ARG to "2026-12-20"))).assertDoesNotExist()
    }
    // A week's days are radio buttons: only the selected one is checked, so the launcher
    // outlines a tapped day itself; the tap then picks that day, and the uncheck of the old one picks nothing.
    val context = ApplicationProvider.getApplicationContext<Context>()
    val week = load().weeks.first { today in it.days }
    val picker = weekPicker(context, 7, week, today).apply(context, FrameLayout(context)) as RadioGroup
    val checked = (0 until picker.childCount).filter { (picker.getChildAt(it) as RadioButton).isChecked }
    expect(checked == listOf(week.days.indexOf(today)), "only the selected day's button is checked: $checked")
    val sunday = LocalDate.parse("2026-12-20")
    fun tap(checked: Boolean) = shadowOf(DayReceiver.intent(context, 7, sunday)).savedIntent.putExtra(RemoteViews.EXTRA_CHECKED, checked)
    expect(DayReceiver.picked(tap(true)) == (7 to sunday), "a checked day is picked for its widget")
    expect(DayReceiver.picked(tap(false)) == null, "the day the group lets go of is not")
    // The title is today, as the panel's hero, and its tap goes back to today (a null day).
    val title = titleViews(context, 7, today).apply(context, FrameLayout(context))
    expect(title.contentDescription == "December 19", "the title names today: ${title.contentDescription}")
    expect(DayReceiver.picked(shadowOf(DayReceiver.today(context, 7)).savedIntent) == (7 to null), "the title asks for today")
    val p = mutablePreferencesOf()
    WidgetState.selectDay(p, LocalDate.parse("2026-12-20"), today)
    render(load(p)) {
      // The list's header names the selected day; the title stays on today (load(p).today).
      onNode(hasText("Sun, Dec 20")).assertExists()
      onNode(hasText("Escovar os dentes")).assertExists()
    }
    // Another selected day stays across midnight; a selected today moves on.
    expect(load(p, on = today.plusDays(2)).day == LocalDate.parse("2026-12-20"), "another day stays selected")
    expect(load(mutablePreferencesOf(), on = today.plusDays(1)).day == today.plusDays(1), "today follows the clock")
    val tapped = mutablePreferencesOf().also { WidgetState.selectDay(it, today, today) }
    expect(load(tapped, on = today.plusDays(1)).day == today.plusDays(1), "today tapped still follows the clock")
    // A day of the month around brings its month; ‹ › step from it; the title goes back to today.
    WidgetState.selectDay(p, LocalDate.parse("2027-01-02"), today)
    expect(load(p).month.toString() == "2027-01", "outside day shows its month")
    WidgetState.moveMonth(p, -1, today)
    expect(p[WidgetKeys.MONTH] == null && load(p).month.toString() == "2026-12", "back on today's month follows today")
    WidgetState.moveMonth(p, 1, today)
    render(load(p)) { onNode(hasText("JAN 2027")).assertExists() }
    WidgetState.goToToday(p)
    expect(load(p).day == today && load(p).month.toString() == "2026-12", "the title goes back to today")
  }

  @Test
  fun aSecondTapBeforeTheRedrawDoesNothing() {
    val day = today.toString()
    val daily = db.tasks.create("Escovar", day, repeat = "daily")
    // Each write says the panel's sound for it; a stale one plays none.
    expect(WriteAction.write(db, WriteAction.DONE, "$daily $day") == Sounds.COMPLETE, "checking plays complete")
    expect(WriteAction.write(db, WriteAction.DONE, "$daily $day") == null, "a stale check plays nothing")
    expect(db.tasks.find(daily).day == today.plusDays(1).toString(), "one tap advances one day: ${db.tasks.find(daily).day}")

    val copy = db.tasks.listDay(day, day).done.single { it.title == "Escovar" }.id
    expect(WriteAction.write(db, WriteAction.UNDONE, "$copy $day") == null, "unchecking plays nothing, as in the panel")
    // The copy is gone now: the old code threw StoreError here, which kills the widget's receiver.
    WriteAction.write(db, WriteAction.UNDONE, "$copy $day")
    expect(db.tasks.find(daily).day == day, "reopened once")

    val water = db.habits.create(HabitFields("Vitamina", "once", (0..6).toList()), day)
    expect(WriteAction.write(db, WriteAction.HABIT, "$water $day false") == Sounds.COMPLETE, "a habit's ✓ plays complete")
    WriteAction.write(db, WriteAction.HABIT, "$water $day false")
    expect(db.habits.forDay(day).single { it.id == water }.done, "a double ✓ stays done")
    expect(WriteAction.write(db, WriteAction.HABIT, "$water $day true") == Sounds.WONT_DO, "taking it back plays wont-do")
  }
}
