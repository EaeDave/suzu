package xyz.eaedave.suzu.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// The desktop's SQLite schema at TaskStore v11 (tasks/TaskStore.js), table for
// table and column for column, so sync rows map one to one. Room only creates
// and migrates the tables: the stores read and write them with SQL ported from
// the plugin. A synced table or column also changes in TaskStore.js,
// sync/SyncClient.js TABLES and server/internal/syncing/schema.go.

@Entity(tableName = "tasks", indices = [Index("day", name = "tasks_day"), Index("list_id", name = "tasks_list")])
data class TaskEntity(
  @PrimaryKey val id: String,
  val title: String,
  val day: String,
  @ColumnInfo(defaultValue = "0") val important: Int,
  val done_at: String?,
  val time: String?,
  // Local only: the moment up to which this phone handled the reminders.
  val notified_at: String?,
  val repeat: String?,
  val created_at: String,
  val series_id: String?,
  @ColumnInfo(defaultValue = "0") val wont_do: Int,
  val reminders: String?,
  val list_id: String?,
  val icon: String?,
  val updated_at: String,
  val deleted_at: String?,
)

@Entity(tableName = "lists")
data class ListEntity(
  @PrimaryKey val id: String,
  val name: String,
  val color: String,
  val position: Int,
  val created_at: String,
  val updated_at: String,
  val deleted_at: String?,
)

@Entity(tableName = "habits")
data class HabitEntity(
  @PrimaryKey val id: String,
  val title: String,
  val icon: String?,
  val mode: String,
  val goal: Double,
  @ColumnInfo(defaultValue = "") val unit: String,
  val step: Double,
  val days: String,
  val position: Int,
  val archived_at: String?,
  val created_day: String,
  val created_at: String,
  val times_since: String?,
  val updated_at: String,
  val deleted_at: String?,
)

@Entity(tableName = "habit_logs", indices = [Index("habit_id", "day", name = "habit_logs_habit")])
data class HabitLogEntity(
  @PrimaryKey val id: String,
  val habit_id: String,
  val day: String,
  val amount: Double,
  val goal: Double,
  val updated_at: String,
  val deleted_at: String?,
)

@Entity(tableName = "habit_times", indices = [Index("habit_id", name = "habit_times_habit")])
data class HabitTimeEntity(
  @PrimaryKey val id: String,
  val habit_id: String,
  val time: String,
  val updated_at: String,
  val deleted_at: String?,
)

// Local only: which habit reminder times this phone already sent on a day.
@Entity(tableName = "habit_notified", primaryKeys = ["habit_id", "day", "time"])
data class HabitNotifiedEntity(
  val habit_id: String,
  val day: String,
  val time: String,
  val notification_id: Int?,
  val session: String?,
)

@Entity(tableName = "custom_holidays")
data class CustomHolidayEntity(
  @PrimaryKey val id: String,
  val day: String,
  val name: String,
  val yearly: Int,
  val created_at: String,
  val updated_at: String,
  val deleted_at: String?,
)

// Until when the bell that waits was seen: one row, "bell".
@Entity(tableName = "bell_seen")
data class BellSeenEntity(
  @PrimaryKey val id: String,
  val at: String,
  val updated_at: String,
  val deleted_at: String?,
)

// Local only: small choices as JSON (sync settings, the widget's list filter).
@Entity(tableName = "prefs")
data class PrefEntity(
  @PrimaryKey val key: String,
  val value: String?,
)

// What the sync server holds of each row: the updated_at it last has
// (sync/SyncClient.js).
@Entity(tableName = "sync_state", primaryKeys = ["tbl", "id"])
data class SyncStateEntity(
  val tbl: String,
  val id: String,
  val updated_at: String,
)
