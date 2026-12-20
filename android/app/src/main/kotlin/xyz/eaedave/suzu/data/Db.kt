package xyz.eaedave.suzu.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Database(
  entities = [
    TaskEntity::class, ListEntity::class, HabitEntity::class, HabitLogEntity::class, HabitTimeEntity::class,
    HabitNotifiedEntity::class, PrefEntity::class, SyncStateEntity::class,
  ],
  version = 1,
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

  fun <T> write(block: (Tx) -> T): T = room.runInTransaction<T> { block(Tx(room.openHelper.writableDatabase)) }

  fun <T> read(block: (Tx) -> T): T = write(block)

  companion object {
    @Volatile private var shared: Db? = null

    fun get(context: Context): Db = shared ?: synchronized(this) {
      shared ?: Db(Room.databaseBuilder(context.applicationContext, SuzuDatabase::class.java, "suzu.db").build()).also { shared = it }
    }

    /** A throwaway database for tests; main-thread queries allowed. */
    fun inMemory(context: Context): Db =
      Db(Room.inMemoryDatabaseBuilder(context, SuzuDatabase::class.java).allowMainThreadQueries().build())
  }
}

/** One row as SQLite gives it: Long, Double, String or null by column name. */
typealias Row = Map<String, Any?>

/** SQL inside a transaction, the way the plugin's tx.executeSql is used. */
class Tx(private val db: SupportSQLiteDatabase) {
  fun rows(sql: String, vararg args: Any?): List<Row> = db.query(SimpleSQLiteQuery(sql, args)).use { c ->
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

internal fun Any?.str(): String? = this as String?
internal fun Any?.long(): Long = (this as Number).toLong()
internal fun Any?.double(): Double = (this as Number).toDouble()
