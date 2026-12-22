package xyz.eaedave.suzu.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.LazyListScope
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateStyle
import java.util.Locale
import kotlin.math.roundToInt
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.HolidayEntry
import xyz.eaedave.suzu.data.Icons
import xyz.eaedave.suzu.data.Task
import xyz.eaedave.suzu.data.TaskList
import xyz.eaedave.suzu.ui.SuzuColors

/**
 * Dates read in the app's language, like its strings, in that language's word
 * order. Read on each use: picking another language keeps the process.
 */
private val LOCALE get() = Locale.getDefault()
private fun pattern(skeleton: String) = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(LOCALE, skeleton), LOCALE)
private val SHORT_DATE get() = pattern("MMMd")
private val DAY_TITLE get() = pattern("EEEMMMd")
private val TITLE get() = pattern("MMMMd")

/** The desktop's shades of the foreground (Qt.darker), fixed. */
private object Shade {
  val dimmed = Color(0xFFA7A8A7) // darker 1.5
  val weekend = Color(0xFFACAEAD) // darker 1.45
  val week = Color(0xFF838584) // darker 1.9
  val outside = Color(0xFF727372) // darker 2.2
  val doneTitle = Color(0xFF7D7E7D) // darker 2
  val pickedRow = Color(0xFF1C1819)
}

/** ListStore.COLORS by name, as the desktop theme defines them (lists/ListColors.qml). */
private val LIST_COLORS = mapOf(
  "red" to Color(0xFFC38B7B), "yellow" to Color(0xFF6B5E73), "green" to Color(0xFF87A9B0),
  "cyan" to Color(0xFFA5A0B6), "blue" to Color(0xFFB59790), "magenta" to Color(0xFFC4D8E2),
)

private object Glyph {
  const val CHECK = "\uDB80\uDD2C" // F012C
  const val CLOSE = "\uDB80\uDD56" // F0156
  const val PLUS = "\uDB81\uDC15" // F0415
  const val STAR = "\uDB81\uDCCE" // F04CE
  const val REPEAT = "\uDB81\uDC56" // F0456
  const val BELL = "\uDB80\uDC9C" // F009C
  const val DOWN = "\uDB80\uDD40" // F0140
  const val RIGHT = "\uDB80\uDD42" // F0142
  const val LEFT = "\uDB80\uDD41" // F0141
  const val LIST = "\uDB80\uDE79" // F0279
  const val SMILE = "\uDB80\uDDF2" // F01F2
  const val CUP = "\uDB82\uDCC9" // F08C9
}

private fun style(color: Color, size: TextUnit = 13.sp, bold: Boolean = false, align: TextAlign = TextAlign.Start, strike: Boolean = false) =
  TextStyle(
    color = ColorProvider(color),
    fontSize = size,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    textAlign = align,
    textDecoration = if (strike) TextDecoration.LineThrough else TextDecoration.None,
    fontFamily = FontFamily.Monospace,
  )

private fun stateTap(op: String, arg: String? = null): Action =
  actionRunCallback<StateAction>(if (arg == null) actionParametersOf(Params.OP to op) else actionParametersOf(Params.OP to op, Params.ARG to arg))

private fun writeTap(op: String, arg: String): Action = actionRunCallback<WriteAction>(actionParametersOf(Params.OP to op, Params.ARG to arg))

private fun Context.px(dp: Dp) = (dp.value * resources.displayMetrics.density).toInt()

/** A Nerd Font glyph, tinted. */
@Composable
private fun Icon(glyph: String, color: Color, size: Dp, modifier: GlanceModifier = GlanceModifier) {
  val context = LocalContext.current
  Image(
    ImageProvider(Bitmaps.glyph(context, glyph, context.px(size), (color.alpha * 255).roundToInt())),
    contentDescription = null,
    modifier = modifier.size(size),
    colorFilter = ColorFilter.tint(ColorProvider(color.copy(alpha = 1f))),
  )
}

@Composable
private fun Dot(color: Color, size: Dp, ring: Color? = null) {
  // A ring is a dot with the cell's color inside.
  Box(GlanceModifier.size(size).cornerRadius(size / 2).background(color), contentAlignment = Alignment.Center) {
    if (ring != null) Box(GlanceModifier.size(size - 2.dp).cornerRadius(size / 2).background(ring)) {}
  }
}

@Composable
private fun Divider(modifier: GlanceModifier = GlanceModifier) {
  Box(modifier.fillMaxWidth().height(1.dp).background(SuzuColors.divider)) {}
}

fun listColor(lists: List<TaskList>, listId: String?): Color =
  lists.firstOrNull { it.id == listId }?.let { LIST_COLORS[it.color] } ?: SuzuColors.accent

/**
 * The whole widget: calendar and day when it is tall (`big`), only the day otherwise.
 * Glance keeps at most 10 children per Row or Column (the rest are dropped): long ones nest.
 */
@Composable
fun WidgetContent(data: WidgetData, big: Boolean) {
  Column(GlanceModifier.fillMaxSize().background(SuzuColors.background).padding(horizontal = 14.dp, vertical = 10.dp)) {
    if (big) {
      Column(GlanceModifier.fillMaxWidth()) { Calendar(data) }
      Divider(GlanceModifier.padding(vertical = 2.dp))
    }
    if (big && data.picker) Picker(data, GlanceModifier.defaultWeight()) else Day(data, GlanceModifier.defaultWeight())
  }
}

@Composable
private fun Calendar(data: WidgetData) {
  val context = LocalContext.current
  val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(LocalGlanceId.current)
  AndroidRemoteViews(titleViews(context, appWidgetId, data.today, data.waiting.isNotEmpty()), GlanceModifier.fillMaxWidth().height(44.dp).padding(vertical = 2.dp))
  val progress = (data.today.dayOfYear - 1f) / data.today.lengthOfYear()
  Row(GlanceModifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("${data.today.year}", style = style(SuzuColors.light, 11.sp))
    Spacer(GlanceModifier.width(10.dp))
    Image(
      ImageProvider(Bitmaps.bar(progress, SuzuColors.foreground.toArgb(), SuzuColors.divider.toArgb())),
      contentDescription = null,
      modifier = GlanceModifier.defaultWeight().height(4.dp),
      contentScale = ContentScale.FillBounds,
    )
    Spacer(GlanceModifier.width(10.dp))
    Text("${Math.round(progress * 100)}%", style = style(SuzuColors.light, 11.sp))
  }
  Row(GlanceModifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("W", GlanceModifier.width(24.dp), style = style(Shade.week, 10.sp, align = TextAlign.Center))
    Spacer(GlanceModifier.width(9.dp))
    for (day in data.weeks.first().days) {
      Text(day.dayOfWeek.getDisplayName(DateStyle.SHORT, LOCALE).uppercase(LOCALE), GlanceModifier.defaultWeight(), style = style(Shade.dimmed, 10.sp, align = TextAlign.Center))
    }
  }
  Column(GlanceModifier.fillMaxWidth()) {
    for (week in data.weeks) {
      Row(GlanceModifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(GlanceModifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
          Text("${week.number}", GlanceModifier.width(24.dp), style = style(Shade.week, 10.sp, align = TextAlign.Center))
          Spacer(GlanceModifier.width(4.dp))
          Box(GlanceModifier.width(1.dp).fillMaxHeight().background(SuzuColors.divider)) {}
          Spacer(GlanceModifier.width(4.dp))
        }
        // The week's tap targets under the drawn days, which take no taps.
        Box(GlanceModifier.defaultWeight().fillMaxHeight()) {
          AndroidRemoteViews(weekPicker(context, appWidgetId, week, data.day), GlanceModifier.fillMaxSize())
          Row(GlanceModifier.fillMaxSize()) {
            for (day in week.days) DayCell(data, day, GlanceModifier.defaultWeight())
          }
        }
      }
    }
  }
  Row(GlanceModifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
    ListChip(data)
    Spacer(GlanceModifier.defaultWeight())
    Text("‹", GlanceModifier.padding(horizontal = 14.dp, vertical = 8.dp).clickable(stateTap(StateAction.MONTH, "-1")), style = style(SuzuColors.foreground, 15.sp))
    Text(
      "${data.month.month.getDisplayName(DateStyle.SHORT, LOCALE).uppercase(LOCALE)} ${data.month.year}",
      GlanceModifier.width(84.dp),
      style = style(SuzuColors.light, 12.sp, align = TextAlign.Center),
    )
    Text("›", GlanceModifier.padding(horizontal = 14.dp, vertical = 8.dp).clickable(stateTap(StateAction.MONTH, "1")), style = style(SuzuColors.foreground, 15.sp))
  }
}

/**
 * The mark and "Month D" title, always today as the panel's hero. Tapping it goes
 * back to today; it turns the accent while pressed (res/color/widget_title.xml),
 * so the tap shows before the redraw does. `ringing` puts the ringing bell in the mark's place.
 */
internal fun titleViews(context: Context, appWidgetId: Int, today: LocalDate, ringing: Boolean = false) = RemoteViews(context.packageName, R.layout.widget_title).apply {
  val title = TITLE.format(today)
  setImageViewBitmap(R.id.text, Bitmaps.title(context, title, context.px(40.dp)))
  setViewVisibility(R.id.mark, if (ringing) View.INVISIBLE else View.VISIBLE)
  setViewVisibility(R.id.bell, if (ringing) View.VISIBLE else View.GONE)
  setContentDescription(R.id.title, title)
  setOnClickPendingIntent(R.id.title, DayReceiver.today(context, appWidgetId))
}

/**
 * A calendar week's radio buttons, the selected day checked: the launcher
 * outlines a tapped day on the tap itself, then [DayReceiver] shows it below.
 */
internal fun weekPicker(context: Context, appWidgetId: Int, week: Week, selected: LocalDate) =
  RemoteViews(context.packageName, R.layout.widget_week).apply {
    week.days.forEachIndexed { i, day ->
      setCompoundButtonChecked(DAY_PICKS[i], day == selected)
      setContentDescription(DAY_PICKS[i], day.format(DAY_TITLE))
      setOnCheckedChangeResponse(DAY_PICKS[i], RemoteViews.RemoteResponse.fromPendingIntent(DayReceiver.intent(context, appWidgetId, day)))
    }
  }

private val DAY_PICKS = intArrayOf(R.id.day0, R.id.day1, R.id.day2, R.id.day3, R.id.day4, R.id.day5, R.id.day6)

/**
 * A day as drawn over its radio button: today filled with the accent (Panel.qml's
 * day cell). Only the selected day takes taps itself, since its checked button
 * ignores them: tapped from the month around, it still brings its month.
 */
@Composable
private fun DayCell(data: WidgetData, day: LocalDate, modifier: GlanceModifier) {
  val inMonth = day.month == data.month.month && day.year == data.month.year
  // Today is the one filled day; its number and dots take the background color to read on it.
  val lit = day == data.today && inMonth
  val mark = data.marks[day.toString()]
  // Up to three dots: open tasks first (filled), then the done ones a list filter brings (rings).
  val dots = mark?.let { m -> (m.lists.map { it to false } + m.doneLists.map { it to true }).take(3) }.orEmpty()
  val cell = if (lit) SuzuColors.accent else SuzuColors.background
  val weekend = day.dayOfWeek.value >= 6
  val number = when {
    lit -> SuzuColors.background
    !inMonth -> Shade.outside
    weekend -> Shade.weekend
    else -> SuzuColors.foreground
  }
  val holiday = data.holidayMarks[day.toString()]
  Box(modifier.fillMaxHeight().padding(2.dp), contentAlignment = Alignment.Center) {
    Column(
      GlanceModifier.fillMaxSize()
        .then(if (lit) GlanceModifier.background(ImageProvider(R.drawable.widget_day_today)) else GlanceModifier)
        .then(if (day == data.day) GlanceModifier.clickable(stateTap(StateAction.DAY, day.toString())) else GlanceModifier),
      verticalAlignment = Alignment.CenterVertically,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        "${day.dayOfMonth}",
        style = style(if (holiday == "holiday" && !lit) (if (inMonth) SuzuColors.accent else SuzuColors.accent.copy(alpha = 0.45f)) else number, 13.sp, bold = day == data.today || holiday == "holiday", align = TextAlign.Center),
      )
      Row(GlanceModifier.height(6.dp), verticalAlignment = Alignment.CenterVertically) {
        dots.forEachIndexed { i, (list, done) ->
          if (i > 0) Spacer(GlanceModifier.width(3.dp))
          var tint = when {
            lit -> SuzuColors.background
            !done && mark!!.overdue -> SuzuColors.red
            else -> listColor(data.lists, list)
          }
          // The months around show theirs faded, like their numbers.
          if (!inMonth) tint = tint.copy(alpha = 0.45f)
          if (done) Dot(tint, 6.dp, ring = cell) else Dot(tint, 4.dp)
        }
      }
    }
    // A holiday's filled dot or a ring day's ring in the top-right corner.
    if (holiday != null) {
      Box(GlanceModifier.fillMaxSize().padding(top = 3.dp, end = 4.dp), contentAlignment = Alignment.TopEnd) {
        var tint = if (lit) SuzuColors.background else SuzuColors.accent
        if (!inMonth) tint = tint.copy(alpha = 0.45f)
        if (holiday == "holiday") Dot(tint, 5.dp) else Dot(tint, 6.dp, ring = cell)
      }
    }
  }
}

@Composable
private fun ListChip(data: WidgetData) {
  val context = LocalContext.current
  Row(
    GlanceModifier.background(ImageProvider(R.drawable.widget_outline)).padding(horizontal = 10.dp, vertical = 7.dp).clickable(stateTap(StateAction.PICKER)),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    val filter = data.filter
    if (filter == null) Icon(Glyph.LIST, SuzuColors.foreground, 13.dp) else Dot(listColor(data.lists, filter.id), 8.dp)
    Spacer(GlanceModifier.width(8.dp))
    Text(filter?.name ?: context.getString(R.string.widget_all_tasks), style = style(SuzuColors.foreground, 12.sp), maxLines = 1)
  }
}

@Composable
private fun Picker(data: WidgetData, modifier: GlanceModifier) {
  val context = LocalContext.current
  Column(modifier.fillMaxWidth()) {
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 12.dp).clickable(stateTap(StateAction.PICKER)), verticalAlignment = Alignment.CenterVertically) {
      Icon(Glyph.LEFT, SuzuColors.light, 12.dp)
      Spacer(GlanceModifier.width(8.dp))
      Text(context.getString(R.string.widget_lists).uppercase(LOCALE), style = style(SuzuColors.light, 11.sp))
    }
    LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
      item { ListRow(null, context.getString(R.string.widget_all_tasks), null, data.filter == null, SuzuColors.foreground) }
      items(data.lists.size) { i ->
        val list = data.lists[i]
        ListRow(list.id, list.name, list.open, data.filter?.id == list.id, listColor(data.lists, list.id))
      }
    }
  }
}

@Composable
private fun ListRow(id: String?, name: String, count: Int?, picked: Boolean, color: Color) {
  Row(
    GlanceModifier.fillMaxWidth().height(46.dp)
      .then(if (picked) GlanceModifier.background(Shade.pickedRow) else GlanceModifier)
      .padding(horizontal = 14.dp)
      .clickable(stateTap(StateAction.LIST, id)),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (id == null) Icon(Glyph.LIST, color, 14.dp) else Box(GlanceModifier.size(14.dp), contentAlignment = Alignment.Center) { Dot(color, 9.dp) }
    Spacer(GlanceModifier.width(14.dp))
    Text(name, GlanceModifier.defaultWeight(), style = style(SuzuColors.foreground, 14.sp), maxLines = 1)
    if (count != null && count > 0) Text("$count", style = style(Shade.dimmed, 12.sp))
  }
}

@Composable
private fun Day(data: WidgetData, modifier: GlanceModifier) {
  val context = LocalContext.current
  Column(modifier.fillMaxWidth()) {
    Row(GlanceModifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(data.day.format(DAY_TITLE), GlanceModifier.defaultWeight().clickable(stateTap(StateAction.TODAY)), style = style(SuzuColors.foreground, 17.sp, bold = true), maxLines = 1)
      if (data.dayTotal > 0) Text("${data.dayDone}/${data.dayTotal}", style = style(SuzuColors.light, 12.sp))
    }
    if (data.holidays.isNotEmpty()) {
      // At most 10 children per Column in Glance.
      Column(GlanceModifier.fillMaxWidth().padding(bottom = 8.dp)) { data.holidays.take(10).forEach { HolidayRow(it) } }
    }
    Row(
      GlanceModifier.fillMaxWidth().height(40.dp).background(ImageProvider(R.drawable.widget_outline)).padding(horizontal = 12.dp)
        .clickable(actionStartActivity(EditContract.newTask(context, data.day, data.filter?.id))),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(Glyph.SMILE, Shade.dimmed, 16.dp)
      Spacer(GlanceModifier.width(10.dp))
      Text(context.getString(R.string.widget_add_task), style = style(Shade.dimmed, 13.sp))
    }
    LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 6.dp)) { dayItems(context, data) }
  }
}

private fun LazyListScope.dayItems(context: Context, data: WidgetData) {
  val tasks = data.tasks
  if (data.habits.isNotEmpty()) {
    item {
      SectionRow(
        context.getString(R.string.widget_habits), "${data.habits.count { it.done }}/${data.habits.size}",
        if (data.habitsOpen) Glyph.DOWN else Glyph.RIGHT, stateTap(StateAction.HABITS),
      )
    }
    if (data.habitsOpen) items(data.habits.size) { HabitRow(data, data.habits[it]) }
    item { Divider(GlanceModifier.padding(vertical = 6.dp)) }
  }
  if (tasks.overdue.isNotEmpty()) {
    item { Label(context.getString(R.string.widget_overdue), SuzuColors.red) }
    items(tasks.overdue.size) { TaskRow(data, tasks.overdue[it], overdue = true) }
  }
  if (data.isToday && tasks.open.isNotEmpty()) item { Label(context.getString(R.string.widget_today), Shade.dimmed) }
  items(tasks.open.size) { TaskRow(data, tasks.open[it]) }
  val completed = data.completed
  if (completed.isNotEmpty()) {
    item { Divider(GlanceModifier.padding(vertical = 6.dp)) }
    item {
      SectionRow(
        context.getString(R.string.widget_completed), "${completed.size}",
        if (data.completedOpen) Glyph.DOWN else Glyph.RIGHT, stateTap(StateAction.COMPLETED),
      )
    }
    if (data.completedOpen) items(completed.size) { TaskRow(data, completed[it]) }
  }
  if (tasks.overdue.isEmpty() && tasks.open.isEmpty() && completed.isEmpty()) {
    item {
      Text(
        context.getString(if (data.isToday) R.string.widget_nothing_today else R.string.widget_nothing_day),
        GlanceModifier.fillMaxWidth().padding(top = 28.dp),
        style = style(Shade.dimmed, 13.sp, align = TextAlign.Center),
      )
    }
  }
}

/** "Holiday: Name" with its scope at the right and the law under it; holidays in the accent, the rest muted with a ring. */
@Composable
private fun HolidayRow(entry: HolidayEntry) {
  val context = LocalContext.current
  val strong = entry.kind == "holiday"
  val color = if (strong) SuzuColors.accent else Shade.dimmed
  Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
    Box(GlanceModifier.size(12.dp).padding(top = 4.dp), contentAlignment = Alignment.Center) {
      if (strong) Dot(color, 6.dp) else Dot(color, 7.dp, ring = SuzuColors.background)
    }
    Spacer(GlanceModifier.width(8.dp))
    Column(GlanceModifier.defaultWeight()) {
      Text(holidayLine(context, entry), style = style(color, 12.sp), maxLines = 2)
      if (entry.law != "") Text(entry.law, style = style(Shade.outside, 10.sp), maxLines = 2)
    }
    Spacer(GlanceModifier.width(8.dp))
    Text(context.getString(SCOPES[entry.scope] ?: R.string.holiday_scope_national), style = style(Shade.week, 11.sp))
  }
}

private val SCOPES = mapOf(
  "national" to R.string.holiday_scope_national, "state" to R.string.holiday_scope_state,
  "city" to R.string.holiday_scope_city, "mine" to R.string.holiday_scope_mine,
)

/** "Holiday: Name", with a half day's period ("until 14:00"). */
internal fun holidayLine(context: Context, entry: HolidayEntry): String {
  val kind = context.getString(
    when (entry.kind) {
      "holiday" -> R.string.holiday_kind_holiday
      "optional" -> R.string.holiday_kind_optional
      else -> R.string.holiday_kind_commemorative
    },
  )
  val period = Regex("^([<>])(\\d{1,2}):(\\d{2})$").find(entry.period)?.destructured?.let { (side, h, m) ->
    val hour = if (m == "00") context.getString(R.string.holiday_hour_whole, h.toInt()) else context.getString(R.string.holiday_hour, h.toInt(), m.toInt())
    " (" + context.getString(if (side == "<") R.string.holiday_until else R.string.holiday_from, hour) + ")"
  } ?: ""
  return "$kind: ${entry.name}$period"
}

@Composable
private fun Label(text: String, color: Color) {
  Text(text.uppercase(LOCALE), GlanceModifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), style = style(color, 11.sp))
}

@Composable
private fun SectionRow(text: String, count: String, chevron: String, tap: Action) {
  Row(GlanceModifier.fillMaxWidth().height(32.dp).clickable(tap), verticalAlignment = Alignment.CenterVertically) {
    Icon(chevron, Shade.dimmed, 11.dp)
    Spacer(GlanceModifier.width(8.dp))
    Text(text.uppercase(LOCALE), GlanceModifier.defaultWeight(), style = style(Shade.dimmed, 11.sp))
    Text(count, style = style(Shade.dimmed, 11.sp))
  }
}

@Composable
private fun HabitRow(data: WidgetData, habit: Habit) {
  val context = LocalContext.current
  val amount = { v: Double -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString() }
  Row(GlanceModifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(if (Icons.has(habit.icon)) Icons.glyph(habit.icon) else Glyph.CUP, if (habit.done) Shade.dimmed else SuzuColors.accent, 17.dp)
    Spacer(GlanceModifier.width(10.dp))
    // The name opens the habit's sheet: a step back or an amount, as the panel's right-click menu.
    Text(
      habit.title,
      GlanceModifier.defaultWeight().clickable(actionStartActivity(EditContract.editHabit(context, habit.id, data.day))),
      style = style(if (habit.done) Shade.doneTitle else if (habit.id in data.waiting) SuzuColors.accent else SuzuColors.foreground, 13.sp),
      maxLines = 1,
    )
    if (habit.mode == "goal") {
      val progress = amount(habit.amount) + "/" + amount(habit.goal)
      Text(if (habit.unit != "") "$progress ${habit.unit}" else progress, style = style(Shade.dimmed, 12.sp), maxLines = 1)
      Spacer(GlanceModifier.width(10.dp))
      Image(
        ImageProvider(Bitmaps.bar((habit.amount / habit.goal).toFloat(), (if (habit.done) Shade.dimmed else SuzuColors.accent).toArgb(), SuzuColors.divider.toArgb())),
        contentDescription = null,
        modifier = GlanceModifier.width(56.dp).height(3.dp),
        contentScale = ContentScale.FillBounds,
      )
    }
    // + while open, ✓ once done; a future day has none. Only a "once" habit's ✓ takes it back.
    if (data.day <= data.today) {
      Spacer(GlanceModifier.width(12.dp))
      val button = if (habit.done) {
        Bitmaps.box(context, context.px(24.dp), SuzuColors.foreground.copy(alpha = 0.12f).toArgb(), 0, Glyph.CHECK, Shade.dimmed.toArgb())
      } else {
        Bitmaps.box(context, context.px(24.dp), 0, SuzuColors.foreground.copy(alpha = 0.55f).toArgb(), Glyph.PLUS, SuzuColors.foreground.toArgb())
      }
      val tappable = !habit.done || habit.mode == "once"
      Image(
        ImageProvider(button),
        contentDescription = context.getString(if (habit.done) R.string.widget_habit_done else R.string.widget_habit_add, habit.title),
        modifier = GlanceModifier.size(24.dp).then(if (tappable) GlanceModifier.clickable(writeTap(WriteAction.HABIT, "${habit.id} ${data.day} ${habit.done}")) else GlanceModifier),
      )
    }
  }
}

@Composable
private fun TaskRow(data: WidgetData, task: Task, overdue: Boolean = false) {
  val context = LocalContext.current
  val check = when {
    // A late task asks first whether it was done on its due day or today.
    overdue -> actionStartActivity(EditContract.editTask(context, task.id, completeOverdue = true))
    task.done -> writeTap(WriteAction.UNDONE, "${task.id} ${task.day}")
    else -> writeTap(WriteAction.DONE, "${task.id} ${task.day}")
  }
  val faded = { c: Color -> if (task.wontDo) c.copy(alpha = 0.6f) else c }
  val label = context.getString(if (task.done) R.string.widget_task_reopen else R.string.widget_task_done, task.title)
  Row(GlanceModifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
    if (overdue || task.wontDo) {
      // A late task opens the question first; a Won't Do box shows its ✕ (and reopens like a done one).
      val box = if (task.wontDo) {
        Bitmaps.box(context, context.px(18.dp), SuzuColors.foreground.copy(alpha = 0.12f).toArgb(), 0, Glyph.CLOSE, Shade.dimmed.toArgb())
      } else {
        Bitmaps.box(context, context.px(18.dp), 0, SuzuColors.border.toArgb(), null, 0)
      }
      Image(ImageProvider(box), contentDescription = label, modifier = GlanceModifier.size(18.dp).clickable(check))
    } else {
      AndroidRemoteViews(taskBox(context, task), GlanceModifier.size(18.dp))
    }
    Spacer(GlanceModifier.width(12.dp))
    if (Icons.has(task.icon)) {
      Icon(Icons.glyph(task.icon), faded(if (task.done) Shade.dimmed else SuzuColors.foreground), 15.dp)
      Spacer(GlanceModifier.width(9.dp))
    }
    TaskTitle(data, task, faded)
    Row(verticalAlignment = Alignment.CenterVertically) { TaskTrailing(task, overdue, task.id in data.waiting, faded) }
  }
}

/**
 * An open or done task's box: a real CheckBox (res/drawable/widget_check.xml
 * draws Bitmaps.box's two looks), so the launcher flips it on the tap itself;
 * [TapActivity] then writes what it flipped to. Its label is the title alone:
 * the box says checked or not itself, right from the tap.
 */
internal fun taskBox(context: Context, task: Task) = RemoteViews(context.packageName, R.layout.widget_task_check).apply {
  setCompoundButtonChecked(R.id.check, task.done)
  setContentDescription(R.id.check, task.title)
  setOnCheckedChangeResponse(R.id.check, RemoteViews.RemoteResponse.fromFillInIntent(TapActivity.check(context, task)))
}

/** The title, then its star; Glance cannot measure text, so the star sits at the end to stay visible on a long title. */
@Composable
private fun RowScope.TaskTitle(data: WidgetData, task: Task, faded: (Color) -> Color) {
  val context = LocalContext.current
  Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
    Text(
      task.title,
      GlanceModifier.defaultWeight().clickable(actionStartActivity(EditContract.editTask(context, task.id))),
      style = style(faded(if (task.done) Shade.doneTitle else if (task.id in data.waiting) SuzuColors.accent else SuzuColors.foreground), 13.sp, strike = task.done && !task.wontDo),
      maxLines = 1,
    )
    if (task.important) {
      Spacer(GlanceModifier.width(6.dp))
      Icon(Glyph.STAR, if (task.done) SuzuColors.accent.copy(alpha = 0.4f) else SuzuColors.accent, 12.dp)
    }
  }
}

@Composable
private fun TaskTrailing(task: Task, overdue: Boolean, waits: Boolean, faded: (Color) -> Color) {
  val context = LocalContext.current
  val trailing = faded(Shade.dimmed)
  if (task.repeat != "") {
    Spacer(GlanceModifier.width(8.dp))
    Icon(Glyph.REPEAT, trailing, 12.dp)
  }
  if (task.reminders.isNotEmpty()) {
    Spacer(GlanceModifier.width(6.dp))
    Icon(Glyph.BELL, trailing, 12.dp)
  }
  if (task.time != "") {
    Spacer(GlanceModifier.width(6.dp))
    Text(task.time, style = style(if (waits) SuzuColors.accent else trailing, 12.sp))
  }
  val note = when {
    overdue -> context.getString(R.string.widget_due_on, LocalDate.parse(task.day).format(SHORT_DATE)) to SuzuColors.red
    task.doneHere -> context.getString(R.string.widget_due_on, LocalDate.parse(task.day).format(SHORT_DATE)) to Shade.dimmed
    task.done && !task.wontDo && task.doneOn != "" && task.doneOn != task.day ->
      context.getString(R.string.widget_done_on, LocalDate.parse(task.doneOn).format(SHORT_DATE)) to SuzuColors.accent
    else -> null
  }
  if (note != null) {
    Spacer(GlanceModifier.width(8.dp))
    Text(note.first, style = style(note.second, 12.sp), maxLines = 1)
  }
}
