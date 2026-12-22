// Package syncing holds what the Suzu plugin and server agree on: the synced
// tables and their columns, and how a sync request is read and checked. It
// knows nothing about HTTP or the database.
//
// The tables mirror the plugin's SQLite (tasks/TaskStore.js, version 10 and
// up), minus what each computer keeps for itself: a task's notified_at, and
// the habit_notified and prefs tables. A synced column lives in three places
// that change together: a TaskStore migration, TABLES in sync/SyncClient.js
// and tables here.
package syncing

import "slices"

// Kind is how a column's values are typed in JSON and stored in SQLite.
type Kind int

const (
	// Text is a JSON string, stored as TEXT.
	Text Kind = iota
	// Int is a JSON whole number within 32 bits (the range the first server kept), stored as INTEGER.
	Int
	// Real is any finite JSON number, stored as REAL.
	Real
)

func (k Kind) String() string {
	switch k {
	case Int:
		return "whole number"
	case Real:
		return "number"
	default:
		return "text"
	}
}

// Column is one synced column. Required columns cannot be null.
type Column struct {
	Name     string
	Kind     Kind
	Required bool
}

// Table is one synced table. Columns is the full row, in order: id, the
// table's own columns, updated_at and deleted_at.
type Table struct {
	Name    string
	Columns []Column
}

// Column names the server adds or every table shares.
const (
	ColumnID        = "id"
	ColumnUpdatedAt = "updated_at"
	ColumnDeletedAt = "deleted_at"
)

func table(name string, own ...Column) Table {
	columns := append([]Column{{ColumnID, Text, true}}, own...)
	columns = append(columns, Column{ColumnUpdatedAt, Text, true}, Column{ColumnDeletedAt, Text, false})
	return Table{Name: name, Columns: columns}
}

// tables are every synced table, in a fixed order; Tables hands out a copy.
var tables = []Table{
	table("tasks",
		Column{"title", Text, true}, Column{"day", Text, true}, Column{"important", Int, true},
		Column{"done_at", Text, false}, Column{"time", Text, false}, Column{"repeat", Text, false},
		Column{"created_at", Text, true}, Column{"series_id", Text, false}, Column{"wont_do", Int, true},
		Column{"reminders", Text, false}, Column{"list_id", Text, false}, Column{"icon", Text, false}),
	table("lists",
		Column{"name", Text, true}, Column{"color", Text, true}, Column{"position", Int, true},
		Column{"created_at", Text, true}),
	table("habits",
		Column{"title", Text, true}, Column{"icon", Text, false}, Column{"mode", Text, true},
		Column{"goal", Real, true}, Column{"unit", Text, true}, Column{"step", Real, true},
		Column{"days", Text, true}, Column{"position", Int, true}, Column{"archived_at", Text, false},
		Column{"created_day", Text, true}, Column{"created_at", Text, true}, Column{"times_since", Text, false}),
	table("habit_logs",
		Column{"habit_id", Text, true}, Column{"day", Text, true}, Column{"amount", Real, true},
		Column{"goal", Real, true}),
	table("habit_times",
		Column{"habit_id", Text, true}, Column{"time", Text, true}),
	// Holidays the owner adds by hand; yearly 1 repeats day's month and day.
	table("custom_holidays",
		Column{"day", Text, true}, Column{"name", Text, true}, Column{"yearly", Int, true},
		Column{"created_at", Text, true}),
	// Until when the bell that waits was seen: one row, "bell".
	table("bell_seen",
		Column{"at", Text, true}),
}

// Tables returns every synced table, in a fixed order.
func Tables() []Table { return slices.Clone(tables) }

// TableNamed finds a synced table by name.
func TableNamed(name string) (Table, bool) {
	for _, t := range tables {
		if t.Name == name {
			return t, true
		}
	}
	return Table{}, false
}

// ColumnNames lists the table's columns in row order.
func (t Table) ColumnNames() []string {
	names := make([]string, len(t.Columns))
	for i, c := range t.Columns {
		names[i] = c.Name
	}
	return names
}
