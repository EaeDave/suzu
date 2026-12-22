package xyz.eaedave.suzu.settings

import android.Manifest
import android.app.LocaleManager
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import java.util.Locale
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.BasicText
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.Duration
import java.time.Instant
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.CustomHoliday
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.HolidayOptions
import xyz.eaedave.suzu.data.Holidays
import xyz.eaedave.suzu.data.StoreError
import xyz.eaedave.suzu.widget.SuzuWidget
import xyz.eaedave.suzu.sync.Sync
import xyz.eaedave.suzu.sync.SyncClient
import xyz.eaedave.suzu.sync.SyncEvents
import xyz.eaedave.suzu.sync.SyncSettings
import xyz.eaedave.suzu.sync.SyncWork
import xyz.eaedave.suzu.ui.Glyphs
import xyz.eaedave.suzu.ui.Mark
import xyz.eaedave.suzu.ui.Sounds
import xyz.eaedave.suzu.ui.Spacing
import xyz.eaedave.suzu.ui.SuzuColors
import xyz.eaedave.suzu.ui.SuzuText
import xyz.eaedave.suzu.update.UpdateOffer
import xyz.eaedave.suzu.update.UpdateState
import xyz.eaedave.suzu.update.Updates
import xyz.eaedave.suzu.update.rememberUpdates
import xyz.eaedave.suzu.widget.SuzuWidgetReceiver

/** The app's only screen: the server to sync with, its status, the permissions and the widget. */
class SettingsActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
    // Debug builds can show the Xiaomi rows on any phone, for screenshots.
    val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val forceXiaomi = debuggable && intent.getBooleanExtra("xiaomi", false)
    // ...and ask another address for the latest release, to try the update sheet.
    val updateUrl = intent.getStringExtra("updateUrl")?.takeIf { debuggable } ?: Updates.LATEST_URL
    setContent {
      Box(Modifier.fillMaxSize()) {
        val updates = rememberUpdates(updateUrl)
        SettingsScreen(forceXiaomi, updates)
        UpdateOffer(updates)
      }
    }
  }
}

private fun Context.open(vararg intents: Intent) {
  for (intent in intents) {
    try {
      startActivity(intent)
      return
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
  }
}

@Composable
private fun SettingsScreen(forceXiaomi: Boolean, updates: UpdateState) {
  val context = LocalContext.current
  val focus = LocalFocusManager.current
  val scope = rememberCoroutineScope()
  val busy by SyncEvents.busy.collectAsState()
  val runs by SyncEvents.runs.collectAsState()
  var settings by remember { mutableStateOf<SyncSettings?>(null) }
  var url by remember { mutableStateOf("") }
  var token by remember { mutableStateOf("") }
  var fieldError by remember { mutableStateOf<Int?>(null) }
  var permissions by remember { mutableStateOf(Permissions.read(context, forceXiaomi)) }
  var lockHelp by remember { mutableStateOf(false) }
  var widgetHelp by remember { mutableStateOf(false) }
  var soundOn by remember { mutableStateOf<Boolean?>(null) }
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(Unit) { soundOn = withContext(Dispatchers.IO) { Sounds.on(context) } }
  LaunchedEffect(runs) {
    val loaded = withContext(Dispatchers.IO) { Sync.client(context).settings() }
    if (settings == null) {
      url = loaded.url
      token = loaded.token
    }
    settings = loaded
  }
  // "2 min ago" keeps counting.
  LaunchedEffect(Unit) {
    while (true) {
      delay(30_000)
      now = System.currentTimeMillis()
    }
  }
  LifecycleResumeEffect(Unit) {
    permissions = Permissions.read(context, forceXiaomi)
    now = System.currentTimeMillis()
    scope.launch(Dispatchers.IO) { SyncWork.pull(context) }
    updates.resumed()
    onPauseOrDispose {}
  }
  val notificationRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (!granted) context.open(Permissions.notificationsIntent(context))
    permissions = Permissions.read(context, forceXiaomi)
  }

  fun connect() {
    focus.clearFocus()
    fieldError = when {
      SyncClient.cleanUrl(url) == "" -> R.string.sync_bad_url
      token.isBlank() -> R.string.sync_need_token
      else -> null
    }
    if (fieldError != null) return
    scope.launch(Dispatchers.IO) { Sync.connect(context, url, token) }
  }

  Column(
    Modifier
      .fillMaxSize()
      .background(SuzuColors.background)
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .verticalScroll(rememberScrollState())
      .padding(horizontal = Spacing.page),
  ) {
    Spacer(Modifier.height(36.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Mark(34.dp)
      Spacer(Modifier.width(Spacing.m))
      BasicText(stringResource(R.string.settings_title), style = SuzuText.title)
    }
    Spacer(Modifier.height(10.dp))
    BasicText(stringResource(R.string.settings_tagline), style = SuzuText.small)

    Spacer(Modifier.height(36.dp))
    BasicText(stringResource(R.string.section_version), style = SuzuText.section)
    Spacer(Modifier.height(Spacing.m))
    VersionRow(updates)

    Divider()
    BasicText(stringResource(R.string.section_server), style = SuzuText.section)
    Spacer(Modifier.height(Spacing.m))
    Field(
      value = url,
      onChange = { url = it; fieldError = null },
      modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Server address" },
      hint = stringResource(R.string.server_hint),
      keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Field(
        value = token,
        onChange = { token = it; fieldError = null },
        modifier = Modifier.weight(1f).semantics { contentDescription = "Token" },
        label = stringResource(R.string.token_label),
        secret = true,
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onDone = { connect() },
      )
      Spacer(Modifier.width(10.dp))
      Box(
        Modifier
          .width(104.dp)
          .height(Spacing.field)
          .background(SuzuColors.foreground)
          .clickable { connect() },
        contentAlignment = Alignment.Center,
      ) {
        BasicText(stringResource(R.string.connect), style = SuzuText.body.copy(color = SuzuColors.background, fontWeight = FontWeight.Bold))
      }
    }
    Spacer(Modifier.height(Spacing.m))
    StatusLine(settings, busy, fieldError, now)

    Divider()
    Row(verticalAlignment = Alignment.CenterVertically) {
      BasicText(stringResource(R.string.section_permissions), style = SuzuText.section, modifier = Modifier.weight(1f))
      BasicText(stringResource(R.string.permissions_count, permissions.granted, permissions.total), style = SuzuText.section)
    }
    Spacer(Modifier.height(Spacing.l))
    PermissionRow(R.string.perm_notifications, permissions.notifications) {
      // Android 12 has no runtime prompt: notifications are switched in the app's settings.
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
      else context.open(Permissions.notificationsIntent(context))
    }
    PermissionRow(R.string.perm_alarms, permissions.exactAlarms) { context.open(Permissions.exactAlarmsIntent(context)) }
    PermissionRow(R.string.perm_battery, permissions.battery) { context.open(Permissions.batteryIntent(context)) }
    PermissionRow(R.string.perm_overlay, permissions.overlay) { context.open(Permissions.overlayIntent(context)) }
    if (permissions.xiaomi) {
      PermissionRow(R.string.perm_lock_screen, permissions.lockScreen == true) {
        context.open(*Permissions.lockScreenIntents(context).toTypedArray())
      }
      PermissionRow(R.string.perm_autostart, permissions.autostart == true) {
        context.open(*Permissions.autostartIntents(context).toTypedArray())
      }
      Row(Modifier.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Glyphs.INFO, SuzuColors.light)
        BasicText(stringResource(R.string.perm_lock), style = SuzuText.body.copy(color = SuzuColors.light), modifier = Modifier.weight(1f))
        SmallButton(R.string.perm_how, SuzuColors.border, SuzuColors.light) { lockHelp = !lockHelp }
      }
      if (lockHelp) BasicText(stringResource(R.string.lock_how), style = SuzuText.small.copy(color = SuzuColors.light), modifier = Modifier.padding(start = 28.dp, bottom = Spacing.s))
      BasicText(stringResource(R.string.xiaomi_note), style = SuzuText.note)
    }

    Divider()
    BasicText(stringResource(R.string.section_sounds), style = SuzuText.section)
    Spacer(Modifier.height(Spacing.l))
    soundOn?.let { on ->
      fun toggle() {
        soundOn = !on
        scope.launch(Dispatchers.IO) {
          Sounds.setOn(context, !on)
          // Turned on: a sample, as the panel's volume bar plays one.
          if (!on) Sounds.play(context, Sounds.COMPLETE)
        }
      }
      Row(Modifier.fillMaxWidth().height(44.dp).clickable { toggle() }, verticalAlignment = Alignment.CenterVertically) {
        Glyph(if (on) Glyphs.VOLUME else Glyphs.VOLUME_OFF, if (on) SuzuColors.foreground else SuzuColors.light)
        BasicText(stringResource(R.string.sounds_label), style = SuzuText.body, modifier = Modifier.weight(1f))
        SmallButton(if (on) R.string.sounds_on else R.string.sounds_off, SuzuColors.border, SuzuColors.light) { toggle() }
      }
    }
    BasicText(stringResource(R.string.sounds_note), style = SuzuText.note)

    // Android 13 and up pick a language per app; older phones follow the system's.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Divider()
      BasicText(stringResource(R.string.section_language), style = SuzuText.section)
      Spacer(Modifier.height(Spacing.l))
      LanguageRow()
      BasicText(stringResource(R.string.language_note), style = SuzuText.note)
    }

    Divider()
    BasicText(stringResource(R.string.section_holidays), style = SuzuText.section)
    Spacer(Modifier.height(Spacing.l))
    HolidaysSection()

    Divider()
    BasicText(stringResource(R.string.section_widget), style = SuzuText.section)
    Spacer(Modifier.height(Spacing.l))
    Box(
      Modifier
        .fillMaxWidth()
        .height(44.dp)
        .border(1.dp, SuzuColors.border)
        .clickable {
          val manager = AppWidgetManager.getInstance(context)
          val pinned = manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(ComponentName(context, SuzuWidgetReceiver::class.java), null, null)
          widgetHelp = !pinned
        },
      contentAlignment = Alignment.Center,
    ) {
      BasicText(stringResource(R.string.add_widget), style = SuzuText.body)
    }
    if (widgetHelp) {
      Spacer(Modifier.height(Spacing.s))
      BasicText(stringResource(R.string.add_widget_manual), style = SuzuText.small)
    }
    Spacer(Modifier.height(Spacing.xl))
  }
}

@Composable
private fun Field(
  value: String,
  onChange: (String) -> Unit,
  modifier: Modifier,
  keyboard: KeyboardOptions,
  hint: String = "",
  label: String = "",
  secret: Boolean = false,
  onDone: () -> Unit = {},
) {
  BasicTextField(
    value = value,
    onValueChange = onChange,
    modifier = modifier,
    singleLine = true,
    textStyle = SuzuText.body.copy(color = if (secret) SuzuColors.light else SuzuColors.foreground),
    cursorBrush = SolidColor(SuzuColors.foreground),
    keyboardOptions = keyboard,
    keyboardActions = KeyboardActions(onDone = { onDone() }),
    visualTransformation = if (secret) PasswordVisualTransformation('•') else androidx.compose.ui.text.input.VisualTransformation.None,
    decorationBox = { inner ->
      Row(
        Modifier
          .height(Spacing.field)
          .border(1.dp, SuzuColors.border)
          .padding(horizontal = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (label != "") {
          BasicText(label, style = SuzuText.body.copy(color = SuzuColors.light))
          Spacer(Modifier.width(Spacing.m))
        }
        Box(Modifier.weight(1f)) {
          if (value == "" && hint != "") BasicText(hint, style = SuzuText.body.copy(color = SuzuColors.muted))
          inner()
        }
      }
    },
  )
}

/** The installed version, what the last check found, and a button: look again, or see the newer one. */
@Composable
private fun VersionRow(updates: UpdateState) {
  val context = LocalContext.current
  val installed = remember { Updates.installed(context).orEmpty() }
  val status = updates.status
  val newer = status?.newer
  val (color, text) = when {
    updates.checking || status == null -> SuzuColors.dim to stringResource(R.string.version_checking)
    newer != null -> SuzuColors.accent to stringResource(R.string.version_newer, newer.version)
    status.answered -> SuzuColors.dim to stringResource(R.string.version_newest, DateFormat.getTimeFormat(context).format(Date(updates.at)))
    else -> SuzuColors.red to stringResource(R.string.version_failed)
  }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      BasicText("Suzu $installed", style = SuzuText.body.copy(fontWeight = FontWeight.Bold))
      Spacer(Modifier.height(Spacing.xs))
      BasicText(text, style = SuzuText.small.copy(color = color))
    }
    Spacer(Modifier.width(10.dp))
    val offer = newer != null && !updates.checking
    Box(
      Modifier
        .width(104.dp)
        .height(Spacing.field)
        .border(1.dp, if (offer) SuzuColors.accent else SuzuColors.border)
        .clickable(enabled = !updates.checking) { if (offer) updates.open() else updates.check(byHand = true) },
      contentAlignment = Alignment.Center,
    ) {
      BasicText(
        stringResource(if (offer) R.string.version_update else R.string.version_look),
        style = SuzuText.body.copy(color = if (offer) SuzuColors.accent else SuzuColors.foreground),
      )
    }
  }
}

@Composable
private fun StatusLine(settings: SyncSettings?, busy: Boolean, fieldError: Int?, now: Long) {
  val (color, text) = when {
    fieldError != null -> SuzuColors.red to stringResource(fieldError)
    settings == null || !settings.on -> SuzuColors.muted to stringResource(R.string.sync_not_connected)
    busy -> SuzuColors.muted to stringResource(R.string.sync_syncing)
    settings.error == "token" -> SuzuColors.red to stringResource(R.string.sync_error_token)
    settings.error == "offline" -> SuzuColors.red to stringResource(R.string.sync_error_offline)
    settings.error != "" -> SuzuColors.red to stringResource(R.string.sync_error_server)
    settings.lastAt == "" -> SuzuColors.muted to stringResource(R.string.sync_syncing)
    else -> SuzuColors.green to stringResource(R.string.sync_synced, agoText(settings.lastAt, now))
  }
  Row(Modifier.fillMaxWidth().padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(7.dp).background(color, CircleShape))
    Spacer(Modifier.width(Spacing.s))
    BasicText(text, style = SuzuText.body.copy(color = if (color == SuzuColors.red) SuzuColors.red else SuzuColors.light), modifier = Modifier.weight(1f))
    if (settings?.on == true) {
      BasicText(stringResource(if (settings.push != null) R.string.push_on else R.string.push_off), style = SuzuText.small)
    }
  }
}

@Composable
private fun agoText(lastAt: String, now: Long): String {
  val minutes = runCatching { Duration.between(Instant.parse(lastAt), Instant.ofEpochMilli(now)).toMinutes() }.getOrDefault(0)
  return when {
    minutes < 1 -> stringResource(R.string.sync_just_now)
    minutes < 60 -> stringResource(R.string.sync_minutes_ago, minutes.toInt())
    else -> stringResource(R.string.sync_hours_ago, (minutes / 60).toInt())
  }
}

@Composable
private fun Divider() {
  Spacer(Modifier.height(36.dp))
  Box(Modifier.fillMaxWidth().height(1.dp).background(SuzuColors.divider))
  Spacer(Modifier.height(36.dp))
}

@Composable
private fun Glyph(glyph: String, color: Color) {
  BasicText(glyph, style = SuzuText.icon.copy(color = color), modifier = Modifier.width(28.dp))
}

/** The languages Suzu speaks, each by its own name; "" follows the phone (res/xml/locales_config.xml). */
private val LANGUAGES = listOf("" to "Auto", "en" to "English", "pt-BR" to "Português")

/**
 * Auto, English or Português: the system keeps the choice for this app, and
 * the activity comes back in the new language (SuzuApp redraws the widget).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LanguageRow() {
  val context = LocalContext.current
  val manager = remember { context.getSystemService(LocaleManager::class.java) }
  val current = remember { manager.applicationLocales.get(0) }
  Row(
    Modifier.fillMaxWidth().height(44.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
  ) {
    Glyph(Glyphs.TRANSLATE, if (current == null) SuzuColors.light else SuzuColors.foreground)
    Spacer(Modifier.weight(1f))
    for ((tag, label) in LANGUAGES) {
      // A language the system set some other way (pt-PT) still lights its chip.
      val selected = if (tag.isEmpty()) current == null else current?.language == Locale.forLanguageTag(tag).language
      Box(
        Modifier
          .height(28.dp)
          .background(if (selected) SuzuColors.muted else Color.Transparent)
          .border(1.dp, if (selected) SuzuColors.activeBorder else SuzuColors.border)
          .clickable(enabled = !selected) {
            manager.applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
          }
          .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
      ) {
        BasicText(label, style = SuzuText.small.copy(color = if (selected) SuzuColors.foreground else SuzuColors.light))
      }
    }
  }
}

@Composable
private fun PermissionRow(label: Int, granted: Boolean, onOpen: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().height(44.dp).then(if (granted) Modifier else Modifier.clickable(onClick = onOpen)),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Glyph(if (granted) Glyphs.CHECK else Glyphs.ALERT, if (granted) SuzuColors.green else SuzuColors.red)
    BasicText(stringResource(label), style = SuzuText.body, modifier = Modifier.weight(1f))
    if (granted) BasicText(stringResource(R.string.perm_on), style = SuzuText.small)
    else SmallButton(R.string.perm_open, SuzuColors.red, SuzuColors.red, onOpen)
  }
}

@Composable
private fun SmallButton(text: Int, border: Color, color: Color, onClick: () -> Unit) {
  Box(
    Modifier.width(64.dp).height(28.dp).border(1.dp, border).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    BasicText(stringResource(text), style = TextStyle(fontFamily = SuzuText.small.fontFamily, fontSize = SuzuText.small.fontSize, color = color, textAlign = TextAlign.Center))
  }
}

/**
 * State, city (searchable), commemorative dates and the user's own holidays.
 * Every change redraws the widget; the user's holidays sync like tasks.
 */
@Composable
private fun HolidaysSection() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val store = remember { Db.get(context).holidays }
  var options by remember { mutableStateOf<HolidayOptions?>(null) }
  var mine by remember { mutableStateOf(emptyList<CustomHoliday>()) }
  var towns by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
  var picking by remember { mutableStateOf<String?>(null) } // "state" or "city"
  var adding by remember { mutableStateOf(false) }

  fun change(write: () -> Unit) {
    scope.launch(Dispatchers.IO) {
      runCatching(write).onFailure { if (it !is StoreError) throw it }
      options = store.options()
      mine = store.list()
      towns = options!!.uf.let { uf -> if (uf == "") emptyList() else Holidays.townsOf(Holidays.data(context), uf) }
      SuzuWidget.refresh(context)
    }
  }
  LaunchedEffect(Unit) {
    withContext(Dispatchers.IO) {
      options = store.options()
      mine = store.list()
      towns = options!!.uf.let { uf -> if (uf == "") emptyList() else Holidays.townsOf(Holidays.data(context), uf) }
    }
  }
  val o = options ?: return
  val cityName = towns.firstOrNull { it.first == o.city }?.second

  ChoiceRow(Glyphs.POUND, R.string.holidays_state, o.uf.ifEmpty { stringResource(R.string.holidays_none) }) { picking = "state" }
  if (o.uf != "") ChoiceRow(Glyphs.POUND, R.string.holidays_city, cityName ?: stringResource(R.string.holidays_none)) { picking = "city" }
  BasicText(stringResource(R.string.holidays_note), style = SuzuText.note)
  Spacer(Modifier.height(Spacing.m))
  Row(Modifier.fillMaxWidth().height(44.dp).clickable { change { store.setCommemorative(!o.commemorative) } }, verticalAlignment = Alignment.CenterVertically) {
    Glyph(Glyphs.STAR_OUTLINE, if (o.commemorative) SuzuColors.foreground else SuzuColors.light)
    BasicText(stringResource(R.string.holidays_commemorative), style = SuzuText.body, modifier = Modifier.weight(1f))
    SmallButton(if (o.commemorative) R.string.sounds_on else R.string.sounds_off, SuzuColors.border, SuzuColors.light) { change { store.setCommemorative(!o.commemorative) } }
  }
  BasicText(stringResource(R.string.holidays_commemorative_note), style = SuzuText.note)

  Spacer(Modifier.height(Spacing.l))
  Row(Modifier.fillMaxWidth().height(44.dp).clickable { adding = !adding }, verticalAlignment = Alignment.CenterVertically) {
    Glyph(Glyphs.LIST, SuzuColors.foreground)
    BasicText(stringResource(R.string.holidays_mine), style = SuzuText.body, modifier = Modifier.weight(1f))
    BasicText("+", style = SuzuText.icon.copy(color = SuzuColors.foreground), modifier = Modifier.semantics { contentDescription = "Add holiday" })
  }
  if (adding) AddHoliday(onCancel = { adding = false }) { day, name, yearly ->
    adding = false
    change { store.add(day, name, yearly) }
  }
  for (h in mine) {
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
      BasicText(h.day.substring(8, 10) + "/" + h.day.substring(5, 7), style = SuzuText.body.copy(color = SuzuColors.accent), modifier = Modifier.width(64.dp))
      // User text: BasicText draws it as plain text.
      BasicText(h.name, style = SuzuText.body, maxLines = 1, modifier = Modifier.weight(1f))
      BasicText(
        if (h.yearly) stringResource(R.string.holidays_every_year) else stringResource(R.string.holidays_only_year, h.day.take(4)),
        style = SuzuText.small,
      )
      val label = stringResource(R.string.holidays_delete, h.name)
      Box(Modifier.size(36.dp).clickable { change { store.remove(h.id) } }.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        BasicText(Glyphs.CLOSE, style = SuzuText.icon.copy(color = SuzuColors.light))
      }
    }
  }

  val none = stringResource(R.string.holidays_none)
  when (picking) {
    "state" -> PickDialog(listOf("" to none) + Holidays.STATES.map { it to it }, search = false, onDismiss = { picking = null }) {
      picking = null
      if (it != o.uf) change { store.setUf(it) }
    }
    "city" -> PickDialog(listOf("" to none) + towns, search = true, onDismiss = { picking = null }) {
      picking = null
      change { store.setCity(it) }
    }
  }
}

@Composable
private fun ChoiceRow(glyph: String, label: Int, value: String, onClick: () -> Unit) {
  Row(Modifier.fillMaxWidth().height(44.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
    Glyph(glyph, SuzuColors.light)
    BasicText(stringResource(label), style = SuzuText.body, modifier = Modifier.weight(1f))
    Box(Modifier.height(28.dp).border(1.dp, SuzuColors.border).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
      BasicText(value, style = SuzuText.small.copy(color = SuzuColors.foreground), maxLines = 1)
    }
  }
}

/** A list of [code, name] to pick from; with `search`, a field filters it by name ignoring accents and case. */
@Composable
private fun PickDialog(items: List<Pair<String, String>>, search: Boolean, onDismiss: () -> Unit, onPick: (String) -> Unit) {
  var query by remember { mutableStateOf("") }
  val plain = { t: String -> java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase() }
  val shown = if (query.isBlank()) items else plain(query.trim()).let { q -> items.filter { plain(it.second).contains(q) } }
  androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().height(520.dp).background(SuzuColors.background).border(1.dp, SuzuColors.border).padding(Spacing.l)) {
      if (search) {
        Field(
          value = query, onChange = { query = it }, modifier = Modifier.fillMaxWidth(),
          hint = stringResource(R.string.holidays_search), keyboard = KeyboardOptions(imeAction = ImeAction.Search),
        )
        Spacer(Modifier.height(Spacing.s))
      }
      androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
        items(shown.size) { i ->
          val (code, name) = shown[i]
          BasicText(name, style = SuzuText.body, modifier = Modifier.fillMaxWidth().clickable { onPick(code) }.padding(vertical = 12.dp))
        }
      }
    }
  }
}

/** Date (the system's date picker), name and "every year". */
@Composable
private fun AddHoliday(onCancel: () -> Unit, onAdd: (String, String, Boolean) -> Unit) {
  val context = LocalContext.current
  var day by remember { mutableStateOf(java.time.LocalDate.now()) }
  var name by remember { mutableStateOf("") }
  var yearly by remember { mutableStateOf(true) }
  Column(Modifier.fillMaxWidth().padding(start = 28.dp, bottom = Spacing.s)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
      Box(
        Modifier.height(Spacing.field).border(1.dp, SuzuColors.border).clickable {
          android.app.DatePickerDialog(context, { _, y, m, d -> day = java.time.LocalDate.of(y, m + 1, d) }, day.year, day.monthValue - 1, day.dayOfMonth).show()
        }.padding(horizontal = Spacing.m),
        contentAlignment = Alignment.Center,
      ) {
        BasicText("%02d/%02d/%d".format(day.dayOfMonth, day.monthValue, day.year), style = SuzuText.body)
      }
      Field(
        value = name, onChange = { name = it }, modifier = Modifier.weight(1f).semantics { contentDescription = "Holiday name" },
        hint = stringResource(R.string.holidays_name), keyboard = KeyboardOptions(imeAction = ImeAction.Done),
        onDone = { if (name.isNotBlank()) onAdd(day.toString(), name, yearly) },
      )
    }
    Spacer(Modifier.height(Spacing.s))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
      Box(
        Modifier.height(28.dp)
          .background(if (yearly) SuzuColors.muted else Color.Transparent)
          .border(1.dp, if (yearly) SuzuColors.activeBorder else SuzuColors.border)
          .clickable { yearly = !yearly }
          .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
      ) {
        BasicText(stringResource(R.string.holidays_every_year), style = SuzuText.small.copy(color = if (yearly) SuzuColors.foreground else SuzuColors.light))
      }
      Spacer(Modifier.weight(1f))
      SmallButton(R.string.holidays_cancel, SuzuColors.border, SuzuColors.light, onCancel)
      SmallButton(R.string.holidays_add, SuzuColors.foreground, SuzuColors.foreground) { if (name.isNotBlank()) onAdd(day.toString(), name, yearly) }
    }
  }
}
