package xyz.eaedave.suzu.data

import android.content.Context
import android.database.Cursor
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.InvalidationTracker
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Database(
  entities = [
    TaskEntity::class, ListEntity::class, HabitEntity::class, HabitLogEntity::class, HabitTimeEntity::class,
    HabitNotifiedEntity::class, PrefEntity::class, SyncStateEntity::class, CustomHolidayEntity::class,
    BellSeenEntity::class,
  ],
  version = 3,
  // 2: custom_holidays (the user's own holidays). 3: bell_seen (what the bell was seen for).
  autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class SuzuDatabase : RoomDatabase()

/** A refused input, worded as the desktop's stores word it. */
class StoreError(message: String) : IllegalArgumentException(message)

/**
 * The phone's database and its stores. Every call blocks: run it off the main
 * thread (Dispatchers.IO, a worker, Glance's provideGlance).
 */
class Db(val room: SuzuDatabase) {
  val tasks = TaskStore(this)
  val lists = ListStore(this)
  val habits = HabitStore(this)
  val holidays = HolidayStore(this)

  fun <T> write(block: (Tx) -> T): T = room.runInTransaction<T> { block(Tx(room.openHelper.writableDatabase)) }

  /**
   * Reads outside a transaction: with WAL each query takes a reader connection,
   * so the widget never waits behind a sync or a reminder check that writes. A
   * block of several queries may see a write land between them; the redraw
   * after that write shows it.
   */
  fun <T> read(block: (Tx) -> T): T = block(Tx(room.openHelper.writableDatabase) { room.query(it) })

  /**
   * Runs `block` on a thread of its own once writes to `tables` stay quiet for
   * [QUIET_MS]: a burst (taps, a sync) is one run, and the widget redraws
   * before it instead of queueing behind it.
   */
  fun afterWrites(name: String, tables: Array<String>, block: () -> Unit) {
    val settle = Settle(HandlerThread(name).apply { start() }.looper, QUIET_MS, block)
    room.invalidationTracker.addObserver(object : InvalidationTracker.Observer(tables) {
      override fun onInvalidated(tables: Set<String>) = settle.poke()
    })
  }

  companion object {
    const val QUIET_MS = 1000L

    @Volatile private var shared: Db? = null

    fun get(context: Context): Db = shared ?: synchronized(this) {
      shared ?: Db(Room.databaseBuilder(context.applicationContext, SuzuDatabase::class.java, "suzu.db").build()).also { shared = it }
    }

    /** A throwaway database for tests; main-thread queries allowed. */
    fun inMemory(context: Context): Db =
      Db(Room.inMemoryDatabaseBuilder(context, SuzuDatabase::class.java).allowMainThreadQueries().build())
  }
}

/** Runs `block` on `looper` once [poke] stops being called for `quietMs`: a burst of pokes is one run. */
class Settle(looper: Looper, private val quietMs: Long, block: () -> Unit) {
  private val handler = Handler(looper)
  private val run = Runnable(block)

  fun poke() {
    handler.removeCallbacks(run)
    handler.postDelayed(run, quietMs)
  }
}

/** One row as SQLite gives it: Long, Double, String or null by column name. */
typealias Row = Map<String, Any?>

/** SQL in one store call (a transaction when it writes), the way the plugin's tx.executeSql is used. */
class Tx(private val db: SupportSQLiteDatabase, private val query: (SupportSQLiteQuery) -> Cursor = db::query) {
  fun rows(sql: String, vararg args: Any?): List<Row> = query(SimpleSQLiteQuery(sql, args)).use { c ->
    val out = ArrayList<Row>(c.count)
    while (c.moveToNext()) {
      val row = HashMap<String, Any?>(c.columnCount)
      for (i in 0 until c.columnCount) {
        row[c.getColumnName(i)] = when (c.getType(i)) {
          android.database.Cursor.FIELD_TYPE_NULL -> null
          android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
          android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
          else -> c.getString(i)
        }
      }
      out.add(row)
    }
    out
  }

  fun first(sql: String, vararg args: Any?): Row? = rows(sql, *args).firstOrNull()

  fun exists(sql: String, vararg args: Any?): Boolean = first(sql, *args) != null

  /** Runs a write; returns how many rows it changed. */
  fun exec(sql: String, vararg args: Any?): Int = db.compileStatement(sql).use { st ->
    args.forEachIndexed { i, value ->
      val at = i + 1
      when (value) {
        null -> st.bindNull(at)
        is String -> st.bindString(at, value)
        is Boolean -> st.bindLong(at, if (value) 1 else 0)
        is Int -> st.bindLong(at, value.toLong())
        is Long -> st.bindLong(at, value)
        is Double -> st.bindDouble(at, value)
        else -> throw IllegalArgumentException("cannot bind ${value::class.simpleName}")
      }
    }
    st.executeUpdateDelete()
  }
}

private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/** A moment as the plugin's toISOString() writes it; stamps compare as text. */
fun isoOf(instant: Instant): String = ISO.format(instant)

fun nowIso(now: String? = null): String = now ?: isoOf(Instant.now())

// Synced rows are outside input: a stamp, a day or a time that does not parse is null.
internal fun millisOf(stamp: String?): Long? = runCatching { Instant.parse(stamp).toEpochMilli() }.getOrNull()

/** A local day and time (HH:MM) in ms. */
internal fun millisOf(day: String?, time: String?): Long? =
  runCatching { LocalDate.parse(day).atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()

internal fun Any?.str(): String? = this as String?
internal fun Any?.long(): Long = (this as Number).toLong()
internal fun Any?.double(): Double = (this as Number).toDouble()
