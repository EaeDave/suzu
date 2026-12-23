package xyz.eaedave.suzu.edit

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.HabitStore
import xyz.eaedave.suzu.data.Icons
import xyz.eaedave.suzu.data.Repeat
import xyz.eaedave.suzu.data.StoreError
import xyz.eaedave.suzu.data.Task
import xyz.eaedave.suzu.data.TaskList
import xyz.eaedave.suzu.data.TaskStore
import xyz.eaedave.suzu.reminders.Bell
import xyz.eaedave.suzu.ui.Glyphs
import xyz.eaedave.suzu.ui.Sounds
import xyz.eaedave.suzu.ui.SuzuColors
import xyz.eaedave.suzu.ui.SuzuText
import xyz.eaedave.suzu.widget.EditContract
import xyz.eaedave.suzu.widget.SuzuWidget
import xyz.eaedave.suzu.widget.listColor

/**
 * The widget's edit sheet over the home screen (EditContract): a new task, an
 * existing one, the overdue "when did you do it" question, or a habit's day.
 */
class EditActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
    val request = Request(
      taskId = intent.getStringExtra(EditContract.EXTRA_TASK_ID),
      day = intent.getStringExtra(EditContract.EXTRA_DAY) ?: LocalDate.now().toString(),
      listId = intent.getStringExtra(EditContract.EXTRA_LIST_ID),
      completeOverdue = intent.getBooleanExtra(EditContract.EXTRA_COMPLETE_OVERDUE, false),
      habitId = intent.getStringExtra(EditContract.EXTRA_HABIT_ID),
    )
    // Whoever opens it, from a notice or the widget, saw what rang.
    Bell.seen(this)
    setContent { Sheet(request, close = ::finish) }
  }
}

private class Request(val taskId: String?, val day: String, val listId: String?, val completeOverdue: Boolean, val habitId: String?)

private class Loaded(val form: EditForm, val lists: List<TaskList>)

// The app's language (the phone's, or the one picked for Suzu), in its own word order.
// Read on each use: picking another language keeps the process.
private val LOCALE get() = Locale.getDefault()
private val DAY_TITLE get() = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(LOCALE, "EEEMMMd"), LOCALE)
private val SHORT_DAY get() = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(LOCALE, "MMMd"), LOCALE)

private enum class Panel { NONE, TIME, REMINDER, REPEAT, LIST, ICON }

@Composable
private fun Sheet(request: Request, close: () -> Unit) {
  val context = LocalContext.current.applicationContext
  val scope = rememberCoroutineScope()
  var loaded by remember { mutableStateOf<Loaded?>(null) }
  var habit by remember { mutableStateOf<Habit?>(null) }
  var confirmDelete by remember { mutableStateOf(false) }
  // One write at a time: a second tap while the first is out would write twice.
  var busy by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    if (request.habitId != null) {
      // Gone, archived or not on that day since the widget drew: nothing to change.
      habit = withContext(Dispatchers.IO) { Db.get(context).habits.forDay(request.day).firstOrNull { it.id == request.habitId } }
      if (habit == null) close()
      return@LaunchedEffect
    }
    val result = withContext(Dispatchers.IO) {
      val db = Db.get(context)
      val lists = db.lists.lists()
      if (request.taskId == null) {
        // A list deleted since the widget drew leaves the task in none.
        Loaded(EditForm(null, request.day, request.listId?.takeIf { id -> lists.any { it.id == id } }), lists)
      } else {
        // Deleted elsewhere since the widget drew: nothing to edit.
        runCatching { db.tasks.find(request.taskId) }.getOrNull()?.let { Loaded(EditForm(it, it.day), lists) }
      }
    }
    if (result == null) close() else loaded = result
  }

  // Writes, plays the panel's sound for it, redraws the widget, closes; a refusal stays open with the store's error.
  // A habit's only refusal is its habit gone (deleted elsewhere): that closes, as opening it would.
  fun act(sound: Int? = null, block: (Db) -> Boolean) {
    if (busy) return
    busy = true
    scope.launch {
      val ok = withContext(Dispatchers.IO) {
        try {
          block(Db.get(context)).also { if (it && sound != null) Sounds.play(context, sound) }
        } catch (e: StoreError) {
          loaded?.form?.error = e.message
          false
        }
      }
      if (ok || habit != null) {
        SuzuWidget.refresh(context)
        close()
      } else {
        busy = false
      }
    }
  }

  Box(
    Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.55f))
      .clickable(interactionSource = null, indication = null, onClick = close)
      .windowInsetsPadding(WindowInsets.statusBars),
  ) {
    val data = loaded
    val shown = habit
    if (data == null && shown == null) return@Box
    Column(
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .clickable(interactionSource = null, indication = null) {}
        .background(SuzuColors.background)
        .border(1.dp, SuzuColors.border)
        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
        .verticalScroll(rememberScrollState())
        .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
    ) {
      Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(48.dp).height(4.dp).background(SuzuColors.muted, RoundedCornerShape(2.dp)))
      }
      if (shown != null) {
        HabitPanel(
          shown,
          request.day,
          stepBack = { act(Sounds.WONT_DO) { HabitEdit.stepBack(it, shown, request.day); true } },
          setAmount = { value -> act(HabitEdit.soundFor(shown.amount, value)) { it.habits.setAmount(shown.id, request.day, value); true } },
        )
        return@Column
      }
      val form = data!!.form
      val task = form.task
      when {
        request.completeOverdue && task != null -> OverdueQuestion(task, close) { onDue -> act(Sounds.COMPLETE) { it.tasks.setDone(task.id, true, onDue = onDue); true } }
        confirmDelete && task != null -> DeleteConfirm(task, cancel = { confirmDelete = false }) { act(Sounds.DELETE) { it.tasks.remove(task.id); true } }
        else -> Editor(
          data,
          save = { act { form.save(it.tasks) } },
          wontDo = { act(Sounds.WONT_DO) { it.tasks.setWontDo(task!!.id); true } },
          reopen = { act { it.tasks.setDone(task!!.id, false); true } },
          delete = { confirmDelete = true },
        )
      }
    }
  }
}

@Composable
private fun Editor(data: Loaded, save: () -> Unit, wontDo: () -> Unit, reopen: () -> Unit, delete: () -> Unit) {
  val form = data.form
  val focus = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  val titleFocus = remember { FocusRequester() }
  var panel by remember { mutableStateOf(Panel.NONE) }
  val editable = !form.closed
  fun open(p: Panel) {
    focus.clearFocus()
    panel = if (panel == p) Panel.NONE else p
  }

  // A new task is typed right away.
  LaunchedEffect(Unit) {
    if (form.task == null) {
      titleFocus.requestFocus()
      keyboard?.show()
    }
  }

  val list = data.lists.firstOrNull { it.id == form.listId }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    BasicText(LocalDate.parse(form.task?.day ?: form.day).format(DAY_TITLE), style = SuzuText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
    BasicText(list?.name ?: stringResource(R.string.edit_no_list), style = SuzuText.small.copy(color = SuzuColors.light), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
    if (list != null) {
      Spacer(Modifier.width(6.dp))
      Box(Modifier.size(7.dp).background(listColor(data.lists, list.id), CircleShape))
    }
  }
  Spacer(Modifier.height(14.dp))

  Row(
    Modifier.fillMaxWidth().height(42.dp).border(1.dp, SuzuColors.light).padding(start = 4.dp, end = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(36.dp).clickable(enabled = editable) { open(Panel.ICON) }.semantics { contentDescription = "Icon" },
      contentAlignment = Alignment.Center,
    ) {
      BasicText(
        if (form.icon != "") Icons.glyph(form.icon) else Glyphs.SMILE,
        style = SuzuText.icon.copy(color = if (form.icon != "") SuzuColors.foreground else SuzuColors.dim),
      )
    }
    Spacer(Modifier.width(4.dp))
    // Titles are user text: a plain field, never markup.
    BasicTextField(
      value = form.title,
      onValueChange = {
        form.title = it
        form.error = null
      },
      enabled = editable,
      singleLine = true,
      textStyle = SuzuText.body.copy(fontSize = 14.sp),
      cursorBrush = SolidColor(SuzuColors.foreground),
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { save() }),
      modifier = Modifier.weight(1f).focusRequester(titleFocus).semantics { contentDescription = "Title" },
      decorationBox = { inner ->
        Box {
          if (form.title == "") BasicText(stringResource(R.string.edit_title_hint), style = SuzuText.body.copy(fontSize = 14.sp, color = SuzuColors.muted))
          inner()
        }
      },
    )
  }
  form.error?.let {
    Spacer(Modifier.height(8.dp))
    BasicText(it, style = SuzuText.small.copy(color = SuzuColors.red))
  }
  Spacer(Modifier.height(18.dp))

  val none = stringResource(R.string.edit_none)
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Tile(Glyphs.CLOCK, R.string.edit_time, form.time.ifEmpty { none }, form.time == "", panel == Panel.TIME, editable) { open(Panel.TIME) }
      // A reminder counts from the time, so it waits for one.
      Tile(Glyphs.BELL, R.string.edit_reminder, remindersSummary(form.reminders).ifEmpty { none }, form.reminders.isEmpty(), panel == Panel.REMINDER, editable && form.time != "") { open(Panel.REMINDER) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Tile(Glyphs.REPEAT, R.string.edit_repeat, repeatSummary(form.repeat, form.weekdays).ifEmpty { none }, form.repeat == "", panel == Panel.REPEAT, editable) { open(Panel.REPEAT) }
      Tile(Glyphs.LIST, R.string.edit_list, list?.name ?: stringResource(R.string.edit_no_list), list == null, panel == Panel.LIST, editable) { open(Panel.LIST) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Tile(
        if (form.important) Glyphs.STAR else Glyphs.STAR_OUTLINE, R.string.edit_important,
        stringResource(if (form.important) R.string.edit_on else R.string.edit_off), !form.important, false, editable,
        valueColor = SuzuColors.accent,
      ) { form.important = !form.important }
      Tile(Glyphs.SMILE, R.string.edit_icon, form.icon.ifEmpty { none }, form.icon == "", panel == Panel.ICON, editable) { open(Panel.ICON) }
    }
  }

  if (editable && panel != Panel.NONE) {
    Spacer(Modifier.height(18.dp))
    when (panel) {
      Panel.TIME -> TimePanel(form)
      Panel.REMINDER -> Chips(R.string.edit_reminder) {
        TaskStore.REMIND_OFFSETS.forEach { offset -> Chip(remindShort(offset), offset in form.reminders) { form.toggleReminder(offset) } }
        Chip(none, form.reminders.isEmpty()) { form.clearReminders() }
      }
      Panel.REPEAT -> {
        Chips(R.string.edit_repeat) {
          Chip(none, form.repeat == "") { form.pickRepeat("") }
          Repeat.KINDS.forEach { kind -> Chip(repeatLabel(kind), form.repeat == kind) { form.pickRepeat(kind) } }
        }
        if (form.repeat == "weekly") {
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            weekOrder().forEach { weekday ->
              Chip(dayOf(weekday).getDisplayName(DateStyle.NARROW, LOCALE), weekday in form.weekdays, Modifier.width(36.dp)) { form.toggleWeekday(weekday) }
            }
          }
        }
      }
      Panel.LIST -> Chips(R.string.edit_list) {
        Chip(stringResource(R.string.edit_no_list), form.listId == null) { form.listId = null }
        data.lists.forEach { l -> Chip(l.name, form.listId == l.id, dot = listColor(data.lists, l.id)) { form.listId = l.id } }
      }
      Panel.ICON -> Chips(R.string.edit_icon) {
        Icons.ICONS.forEach { (key, glyph) ->
          val on = form.icon == key
          Box(
            Modifier.size(36.dp).background(if (on) SuzuColors.accent.copy(alpha = 0.25f) else Color.Transparent)
              .border(1.dp, if (on) SuzuColors.accent else SuzuColors.divider)
              .clickable { form.icon = if (on) "" else key }
              .semantics { contentDescription = key },
            contentAlignment = Alignment.Center,
          ) { BasicText(glyph, style = SuzuText.icon.copy(color = SuzuColors.foreground, fontSize = 18.sp)) }
        }
      }
      Panel.NONE -> {}
    }
  }

  Spacer(Modifier.height(20.dp))
  Box(Modifier.fillMaxWidth().height(1.dp).background(SuzuColors.divider))
  Spacer(Modifier.height(12.dp))
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    if (form.task != null) {
      if (form.closed) TextButton(Glyphs.CHECK, R.string.edit_reopen, SuzuColors.light, reopen)
      else TextButton(Glyphs.CLOSE, R.string.edit_wont_do, SuzuColors.light, wontDo)
      Spacer(Modifier.width(20.dp))
      TextButton(Glyphs.TRASH, R.string.edit_delete, SuzuColors.red, delete)
    }
    Spacer(Modifier.weight(1f))
    if (editable) Button(stringResource(R.string.edit_save), SuzuColors.background, SuzuColors.foreground, filled = true, onClick = save)
  }
}

/**
 * A habit's day, as the panel's right-click menu (HabitSection.qml): one step
 * back (Undo for a "once" habit) while there is something to take back, and
 * for a goal habit the amount typed. A day still to come changes nothing.
 */
@Composable
private fun HabitPanel(habit: Habit, day: String, stepBack: () -> Unit, setAmount: (Double) -> Unit) {
  val focus = LocalFocusManager.current
  var text by remember { mutableStateOf(HabitEdit.amountText(habit.amount)) }
  var error by remember { mutableStateOf<String?>(null) }
  val badAmount = stringResource(R.string.habit_bad_amount, HabitEdit.amountText(HabitStore.MAX_GOAL))
  fun save() {
    val value = HabitEdit.parseAmount(text)
    if (value == null) error = badAmount else setAmount(value)
  }

  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    BasicText(habit.title, style = SuzuText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    BasicText(LocalDate.parse(day).format(DAY_TITLE), style = SuzuText.small.copy(color = SuzuColors.light))
  }
  if (habit.mode == "goal") {
    Spacer(Modifier.height(8.dp))
    BasicText(HabitEdit.progressText(habit), style = SuzuText.small.copy(color = SuzuColors.light))
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().height(3.dp).background(SuzuColors.divider)) {
      Box(Modifier.fillMaxWidth((habit.amount / habit.goal).toFloat().coerceIn(0f, 1f)).height(3.dp).background(SuzuColors.accent))
    }
  }
  Spacer(Modifier.height(18.dp))
  if (day > LocalDate.now().toString()) {
    BasicText(stringResource(R.string.habit_future), style = SuzuText.body.copy(color = SuzuColors.light))
    return
  }
  if (habit.amount > 0) {
    Row(
      Modifier.fillMaxWidth().height(44.dp).border(1.dp, SuzuColors.divider).clickable(onClick = stepBack).padding(horizontal = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val label = if (habit.mode == "once") stringResource(R.string.habit_undo) else HabitEdit.stepBackText(habit)
      BasicText("${Glyphs.UNDO}  $label", style = SuzuText.body, modifier = Modifier.weight(1f))
      if (habit.mode == "goal") {
        val after = (habit.amount - habit.step).coerceAtLeast(0.0)
        BasicText("${HabitEdit.amountText(habit.amount)} → ${HabitEdit.amountText(after)}", style = SuzuText.small.copy(color = SuzuColors.light))
      }
    }
    Spacer(Modifier.height(10.dp))
  }
  if (habit.mode == "goal") {
    Row(
      Modifier.fillMaxWidth().height(44.dp).border(1.dp, SuzuColors.divider).padding(start = 14.dp, end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      BasicText("${Glyphs.POUND}  ${stringResource(R.string.habit_set_amount)}", style = SuzuText.body, modifier = Modifier.weight(1f))
      BasicTextField(
        value = TextFieldValue(text, TextRange(text.length)),
        onValueChange = { text = it.text.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(9); error = null },
        singleLine = true,
        textStyle = SuzuText.body.copy(fontSize = 14.sp, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(SuzuColors.foreground),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); save() }),
        modifier = Modifier.width(88.dp).semantics { contentDescription = "Amount" },
        decorationBox = { inner -> Box(Modifier.height(30.dp).border(1.dp, SuzuColors.accent), contentAlignment = Alignment.Center) { inner() } },
      )
    }
    if (error != null) {
      Spacer(Modifier.height(8.dp))
      BasicText(error!!, style = SuzuText.small.copy(color = SuzuColors.red))
    }
    Spacer(Modifier.height(18.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(SuzuColors.divider))
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      Button(stringResource(R.string.edit_save), SuzuColors.background, SuzuColors.foreground, filled = true) { save() }
    }
  }
}

/** Delete only asks; a misclick must not lose a task. */
@Composable
private fun DeleteConfirm(task: Task, cancel: () -> Unit, confirm: () -> Unit) {
  BasicText(stringResource(R.string.delete_confirm, task.title), style = SuzuText.body.copy(fontSize = 15.sp))
  if (task.repeat != "" && !task.done) {
    Spacer(Modifier.height(8.dp))
    BasicText(stringResource(R.string.delete_repeating), style = SuzuText.body.copy(color = SuzuColors.light))
  }
  Spacer(Modifier.height(24.dp))
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
    Button(stringResource(R.string.edit_cancel), SuzuColors.light, SuzuColors.border, onClick = cancel)
    Button(stringResource(R.string.edit_delete), SuzuColors.background, SuzuColors.red, filled = true, onClick = confirm)
  }
}

/** A late task was done on its due day (the first choice) or today (tasks/DoneDateDialog.qml). */
@Composable
private fun OverdueQuestion(task: Task, cancel: () -> Unit, done: (onDue: Boolean) -> Unit) {
  val due = LocalDate.parse(task.day).format(SHORT_DAY)
  BasicText(stringResource(R.string.done_when, task.title), style = SuzuText.body.copy(fontSize = 15.sp))
  Spacer(Modifier.height(8.dp))
  BasicText(stringResource(R.string.done_was_due, due), style = SuzuText.body.copy(color = SuzuColors.light))
  Spacer(Modifier.height(24.dp))
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
    Button(stringResource(R.string.done_on_due, due), SuzuColors.accent, SuzuColors.accent) { done(true) }
    Button(stringResource(R.string.done_today), SuzuColors.foreground, SuzuColors.border) { done(false) }
    Button(stringResource(R.string.edit_cancel), SuzuColors.light, SuzuColors.border, onClick = cancel)
  }
}

/** HH:MM typed as digits; the colon comes by itself. */
@Composable
private fun TimePanel(form: EditForm) {
  val field = remember { FocusRequester() }
  LaunchedEffect(Unit) { field.requestFocus() }
  val focus = LocalFocusManager.current
  Chips(R.string.edit_time) {
    BasicTextField(
      value = TextFieldValue(form.time, TextRange(form.time.length)),
      onValueChange = {
        val digits = it.text.filter(Char::isDigit).take(4)
        form.pickTime(if (digits.length > 2) digits.take(2) + ":" + digits.drop(2) else digits)
        form.error = null
      },
      singleLine = true,
      textStyle = SuzuText.body.copy(fontSize = 14.sp, textAlign = TextAlign.Center),
      cursorBrush = SolidColor(SuzuColors.foreground),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
      modifier = Modifier.width(88.dp).focusRequester(field).semantics { contentDescription = "Time" },
      decorationBox = { inner ->
        Box(Modifier.height(30.dp).border(1.dp, SuzuColors.light), contentAlignment = Alignment.Center) {
          if (form.time == "") BasicText(stringResource(R.string.edit_time_hint), style = SuzuText.body.copy(color = SuzuColors.muted))
          inner()
        }
      },
    )
    Chip(stringResource(R.string.edit_none), form.time == "") { form.pickTime("") }
  }
}

@Composable
private fun Chips(label: Int, content: @Composable () -> Unit) {
  BasicText(stringResource(label).uppercase(LOCALE), style = SuzuText.section)
  Spacer(Modifier.height(8.dp))
  FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, dot: Color? = null, onClick: () -> Unit) {
  Row(
    modifier.height(30.dp)
      .then(if (on) Modifier.background(SuzuColors.accent) else Modifier.border(1.dp, SuzuColors.muted))
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    if (dot != null) {
      Box(Modifier.size(7.dp).background(dot, CircleShape))
      Spacer(Modifier.width(6.dp))
    }
    BasicText(text, style = SuzuText.small.copy(color = if (on) SuzuColors.background else SuzuColors.light), maxLines = 1)
  }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Tile(
  glyph: String,
  label: Int,
  value: String,
  empty: Boolean,
  selected: Boolean,
  enabled: Boolean,
  valueColor: Color = SuzuColors.foreground,
  onClick: () -> Unit,
) {
  Row(
    Modifier.weight(1f).height(38.dp)
      .border(1.dp, if (selected) SuzuColors.border else SuzuColors.divider)
      .clickable(enabled = enabled, onClick = onClick)
      .alpha(if (enabled) 1f else 0.5f)
      .padding(horizontal = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BasicText("$glyph  ${stringResource(label)}", style = SuzuText.small.copy(color = SuzuColors.light), maxLines = 1)
    Spacer(Modifier.width(8.dp))
    BasicText(
      value,
      style = SuzuText.small.copy(color = if (empty) SuzuColors.dim else valueColor, textAlign = TextAlign.End),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun TextButton(glyph: String, text: Int, color: Color, onClick: () -> Unit) {
  BasicText(
    "$glyph  ${stringResource(text)}",
    style = SuzuText.body.copy(color = color),
    modifier = Modifier.clickable(onClick = onClick).padding(vertical = 8.dp),
  )
}

@Composable
private fun Button(text: String, color: Color, border: Color, filled: Boolean = false, onClick: () -> Unit) {
  Box(
    Modifier.height(34.dp).widthIn(min = 84.dp)
      .then(if (filled) Modifier.background(border) else Modifier.border(1.dp, border))
      .clickable(onClick = onClick)
      .padding(horizontal = 14.dp),
    contentAlignment = Alignment.Center,
  ) {
    BasicText(text, style = TextStyle(fontFamily = SuzuText.body.fontFamily, fontSize = 13.sp, fontWeight = if (filled) FontWeight.Bold else FontWeight.Normal, color = color))
  }
}

@Composable
private fun remindShort(offset: Int) = when (offset) {
  0 -> stringResource(R.string.remind_at_time)
  60 -> stringResource(R.string.remind_short_hour)
  1440 -> stringResource(R.string.remind_short_day)
  else -> stringResource(R.string.remind_short_minutes, offset)
}

@Composable
private fun remindLong(offset: Int) = when (offset) {
  0 -> stringResource(R.string.remind_at_time)
  60 -> stringResource(R.string.remind_hour)
  1440 -> stringResource(R.string.remind_day)
  else -> stringResource(R.string.remind_minutes, offset)
}

/** One reminder reads in full, several short (TaskColumn.qml remindersSummary). */
@Composable
private fun remindersSummary(reminders: List<Int>): String =
  if (reminders.size == 1) remindLong(reminders[0]) else reminders.map { remindShort(it) }.joinToString(", ")

@Composable
private fun repeatLabel(kind: String) = stringResource(
  when (kind) {
    "daily" -> R.string.repeat_daily
    "weekdays" -> R.string.repeat_weekdays
    "weekly" -> R.string.repeat_weekly
    "monthly" -> R.string.repeat_monthly
    else -> R.string.repeat_yearly
  },
)

@Composable
private fun repeatSummary(kind: String, weekdays: List<Int>): String = when (kind) {
  "" -> ""
  "weekly" -> repeatLabel(kind) + " · " + weekOrder().filter { it in weekdays }.joinToString(", ") { dayOf(it).getDisplayName(DateStyle.SHORT, LOCALE) }
  else -> repeatLabel(kind)
}

/** 0 = Sunday, as Repeat stores them. */
private fun dayOf(weekday: Int) = DayOfWeek.of(if (weekday == 0) 7 else weekday)

/** The week from the locale's first day, as the calendar shows it. */
private fun weekOrder(): List<Int> {
  val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek.value % 7
  return (0 until 7).map { (first + it) % 7 }
}
