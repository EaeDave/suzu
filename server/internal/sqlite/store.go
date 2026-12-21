// Package sqlite keeps the synced rows in one SQLite file and runs a sync
// against them: each row is kept only when it is newer than the stored one,
// and every change gets the next rev, the server's own order of changes, so a
// client asks "what changed since rev N" without trusting any clock.
package sqlite

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"strings"
	"time"

	_ "modernc.org/sqlite" // the database/sql driver "sqlite"

	"github.com/EaeDave/suzu/server/internal/syncing"
)

var sqlTypes = map[syncing.Kind]string{syncing.Text: "TEXT", syncing.Int: "INTEGER", syncing.Real: "REAL"}

// Store is the synced data in SQLite.
type Store struct {
	db      *sql.DB
	queries map[string]tableQueries
}

type tableQueries struct {
	upsert  string // the newer change wins; RETURNING rev when it did
	since   string // one SELECT of the UNION over rows past a rev
	winners string // stored rows by id, for refused senders
	insert  string // a row as it is, rev included (the Postgres import)
}

// Open opens (creating it if needed) the database file at path and checks it.
func Open(ctx context.Context, path string) (*Store, error) {
	// Every transaction takes the write lock as it begins (_txlock), so a rev
	// handed out is committed before anyone reads past it; busy_timeout makes
	// a second process (a deploy starting the new server before stopping the
	// old) wait for the lock instead of failing.
	// WAL keeps its default synchronous=FULL: a commit lost to a power cut
	// would hand its revs out again, under cursors devices already hold.
	file := url.URL{Scheme: "file", Path: path, RawQuery: "_txlock=immediate&_pragma=busy_timeout(10000)&_pragma=journal_mode(WAL)"}
	db, err := sql.Open("sqlite", file.String())
	if err != nil {
		return nil, fmt.Errorf("open database: %w", err)
	}
	// One connection: syncs queue in the process, never on SQLITE_BUSY.
	db.SetMaxOpenConns(1)
	if err := db.PingContext(ctx); err != nil {
		_ = db.Close()
		return nil, fmt.Errorf("open database %s: %w", path, err)
	}
	return &Store{db: db, queries: buildQueries()}, nil
}

// Close releases the database.
func (s *Store) Close() { _ = s.db.Close() }

// Ping checks the database answers, for the health check.
func (s *Store) Ping(ctx context.Context) error { return s.db.PingContext(ctx) }

// Migrate creates what is missing; it runs on every start.
func (s *Store) Migrate(ctx context.Context) error {
	statements := []string{
		// The last rev handed out.
		"CREATE TABLE IF NOT EXISTS meta (id INTEGER PRIMARY KEY CHECK (id = 1), rev INTEGER NOT NULL)",
		"INSERT INTO meta (id, rev) VALUES (1, 0) ON CONFLICT (id) DO NOTHING",
		// The phones push reaches; the server's own, never synced.
		"CREATE TABLE IF NOT EXISTS devices (token TEXT PRIMARY KEY, updated_at TEXT NOT NULL)",
	}
	for _, t := range syncing.Tables() {
		defs := make([]string, 0, len(t.Columns)+1)
		for _, c := range t.Columns {
			def := c.Name + " " + sqlTypes[c.Kind]
			if c.Name == syncing.ColumnID {
				def += " PRIMARY KEY"
			} else if c.Required {
				def += " NOT NULL"
			}
			defs = append(defs, def)
		}
		defs = append(defs, "rev INTEGER NOT NULL")
		statements = append(statements,
			fmt.Sprintf("CREATE TABLE IF NOT EXISTS %s (%s)", t.Name, strings.Join(defs, ", ")),
			fmt.Sprintf("CREATE INDEX IF NOT EXISTS %s_rev ON %s (rev)", t.Name, t.Name))
	}
	for _, statement := range statements {
		if _, err := s.db.ExecContext(ctx, statement); err != nil {
			return fmt.Errorf("migrate: %s: %w", statement, err)
		}
	}
	return nil
}

func rowJSON(t syncing.Table) string {
	pairs := make([]string, len(t.Columns))
	for i, c := range t.Columns {
		value := c.Name
		if c.Kind == syncing.Real {
			// SQLite writes a whole REAL as 12.0; the clients got 12 from Postgres.
			value = fmt.Sprintf("IIF(%[1]s = CAST(%[1]s AS INTEGER), CAST(%[1]s AS INTEGER), %[1]s)", c.Name)
		}
		pairs[i] = fmt.Sprintf("'%s', %s", c.Name, value)
	}
	return "json_object(" + strings.Join(pairs, ", ") + ")"
}

// buildQueries writes each table's SQL once. Table and column names come only
// from syncing.Tables; every value goes as a parameter.
func buildQueries() map[string]tableQueries {
	out := make(map[string]tableQueries, len(syncing.Tables()))
	for _, t := range syncing.Tables() {
		names := t.ColumnNames()
		marks := strings.TrimSuffix(strings.Repeat("?, ", len(names)+1), ", ")
		updates := make([]string, 0, len(names))
		for _, name := range names {
			if name != syncing.ColumnID {
				updates = append(updates, name+" = excluded."+name)
			}
		}
		columns := strings.Join(names, ", ") + ", rev"
		// On a tie the stored row stays, so sending the same change again
		// changes nothing.
		upsert := fmt.Sprintf("INSERT INTO %[1]s (%[2]s) VALUES (%[3]s) "+
			"ON CONFLICT (id) DO UPDATE SET %[4]s, rev = excluded.rev WHERE %[1]s.updated_at < excluded.updated_at RETURNING rev",
			t.Name, columns, marks, strings.Join(updates, ", "))
		out[t.Name] = tableQueries{
			upsert:  upsert,
			since:   fmt.Sprintf("SELECT '%s' AS tbl, rev, id, %s AS row FROM %s WHERE rev > ?1", t.Name, rowJSON(t), t.Name),
			winners: fmt.Sprintf("SELECT id, %s AS row FROM %s WHERE id IN (SELECT value FROM json_each(?))", rowJSON(t), t.Name),
			insert:  fmt.Sprintf("INSERT INTO %s (%s) VALUES (%s)", t.Name, columns, marks),
		}
	}
	return out
}

// Sync applies the request's rows and answers with every row past its cursor
// that this request did not just write, plus the stored version of each row
// it refused, so the sender drops its losing copy. A cursor past the last rev
// handed out (the database was recreated or restored) starts over from 0.
func (s *Store) Sync(ctx context.Context, req syncing.Request) (resp syncing.Response, err error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return syncing.Response{}, fmt.Errorf("begin sync: %w", err)
	}
	defer func() {
		if err != nil {
			_ = tx.Rollback()
		}
	}()
	lastRev, err := currentRev(ctx, tx)
	if err != nil {
		return syncing.Response{}, err
	}
	since := req.Since
	if since > lastRev {
		since = 0
	}
	written, refused, latest, err := s.apply(ctx, tx, req.Rows, lastRev)
	if err != nil {
		return syncing.Response{}, err
	}
	if latest != lastRev {
		if _, err = tx.ExecContext(ctx, "UPDATE meta SET rev = ? WHERE id = 1", latest); err != nil {
			return syncing.Response{}, fmt.Errorf("write rev: %w", err)
		}
	}
	page, err := s.changesSince(ctx, tx, since, written)
	if err != nil {
		return syncing.Response{}, err
	}
	if err = s.addWinners(ctx, tx, refused, &page); err != nil {
		return syncing.Response{}, err
	}
	resp = syncing.Response{Rev: page.last, More: page.more, Changes: page.changes, Wrote: len(written) > 0}
	if !page.more {
		resp.Rev = max(latest, page.last)
	}
	if err = tx.Commit(); err != nil {
		return syncing.Response{}, fmt.Errorf("commit sync: %w", err)
	}
	return resp, nil
}

// Rev is the last rev handed out, 0 before the first.
func (s *Store) Rev(ctx context.Context) (int64, error) { return currentRev(ctx, s.db) }

// AddDevice keeps a phone's push token (again: it refreshes the date).
func (s *Store) AddDevice(ctx context.Context, token string) error {
	_, err := s.db.ExecContext(ctx, "INSERT INTO devices (token, updated_at) VALUES (?, ?) ON CONFLICT (token) DO UPDATE SET updated_at = excluded.updated_at",
		token, time.Now().UTC().Format(time.RFC3339Nano))
	if err != nil {
		return fmt.Errorf("add device: %w", err)
	}
	return nil
}

// RemoveDevice forgets a push token; an unknown one is no error.
func (s *Store) RemoveDevice(ctx context.Context, token string) error {
	if _, err := s.db.ExecContext(ctx, "DELETE FROM devices WHERE token = ?", token); err != nil {
		return fmt.Errorf("remove device: %w", err)
	}
	return nil
}

// Devices lists every push token.
func (s *Store) Devices(ctx context.Context) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, "SELECT token FROM devices")
	if err != nil {
		return nil, fmt.Errorf("list devices: %w", err)
	}
	defer rows.Close()
	tokens := []string{}
	for rows.Next() {
		var token string
		if err := rows.Scan(&token); err != nil {
			return nil, fmt.Errorf("list devices: %w", err)
		}
		tokens = append(tokens, token)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("list devices: %w", err)
	}
	return tokens, nil
}

// querier is what both the database and a transaction answer.
type querier interface {
	QueryRowContext(ctx context.Context, query string, args ...any) *sql.Row
}

// currentRev is the last rev handed out, 0 before the first.
func currentRev(ctx context.Context, q querier) (int64, error) {
	var rev int64
	if err := q.QueryRowContext(ctx, "SELECT rev FROM meta WHERE id = 1").Scan(&rev); err != nil {
		return 0, fmt.Errorf("read rev: %w", err)
	}
	return rev, nil
}

// rowKey names one stored version of a row: table, id and rev.
type rowKey struct {
	table, id string
	rev       int64
}

// apply writes each row that is newer than the stored one, each with the rev
// after rev; it returns what was written, the rows refused and the last rev
// handed out.
func (s *Store) apply(ctx context.Context, tx *sql.Tx, rows []syncing.Row, rev int64) (map[rowKey]bool, []syncing.Row, int64, error) {
	written := make(map[rowKey]bool, len(rows))
	var refused []syncing.Row
	for _, row := range rows {
		args := append(append(make([]any, 0, len(row.Values)+1), row.Values...), rev+1)
		var stored int64
		err := tx.QueryRowContext(ctx, s.queries[row.Table.Name].upsert, args...).Scan(&stored)
		switch {
		case errors.Is(err, sql.ErrNoRows):
			refused = append(refused, row)
		case err != nil:
			return nil, nil, 0, fmt.Errorf("write %s %s: %w", row.Table.Name, row.ID(), err)
		default:
			rev = stored
			written[rowKey{row.Table.Name, row.ID(), rev}] = true
		}
	}
	return written, refused, rev, nil
}

type page struct {
	changes []syncing.Change
	listed  map[string]bool // "table:id" of each change
	more    bool
	last    int64 // rev of the last row read, or the cursor when none
}

// changesSince reads the rows past `since`, oldest change first, a page at a
// time, leaving out the versions this request wrote (the sender has them).
func (s *Store) changesSince(ctx context.Context, tx *sql.Tx, since int64, written map[rowKey]bool) (page, error) {
	parts := make([]string, len(syncing.Tables()))
	for i, t := range syncing.Tables() {
		parts[i] = s.queries[t.Name].since
	}
	query := fmt.Sprintf("%s ORDER BY rev LIMIT %d", strings.Join(parts, " UNION ALL "), syncing.Page+1)
	rows, err := tx.QueryContext(ctx, query, since)
	if err != nil {
		return page{}, fmt.Errorf("read changes: %w", err)
	}
	defer rows.Close()
	out := page{changes: []syncing.Change{}, listed: map[string]bool{}, last: since}
	read := 0
	for rows.Next() {
		var table, id string
		var rev int64
		var body []byte
		if err := rows.Scan(&table, &rev, &id, &body); err != nil {
			return page{}, fmt.Errorf("read change: %w", err)
		}
		read++
		if read > syncing.Page {
			out.more = true
			break
		}
		out.last = rev
		if !written[rowKey{table, id, rev}] {
			out.changes = append(out.changes, syncing.Change{Table: table, Row: body})
			out.listed[table+":"+id] = true
		}
	}
	if err := rows.Err(); err != nil {
		return page{}, fmt.Errorf("read changes: %w", err)
	}
	return out, nil
}

// addWinners appends the stored version of each refused row not already in
// the page.
func (s *Store) addWinners(ctx context.Context, tx *sql.Tx, refused []syncing.Row, p *page) error {
	if len(refused) == 0 {
		return nil
	}
	byTable := map[string][]string{}
	for _, row := range refused {
		byTable[row.Table.Name] = append(byTable[row.Table.Name], row.ID())
	}
	for _, t := range syncing.Tables() {
		ids := byTable[t.Name]
		if len(ids) == 0 {
			continue
		}
		list, err := json.Marshal(ids)
		if err != nil {
			return fmt.Errorf("read winners: %w", err)
		}
		if err := s.readWinners(ctx, tx, t.Name, string(list), p); err != nil {
			return err
		}
	}
	return nil
}

func (s *Store) readWinners(ctx context.Context, tx *sql.Tx, table, ids string, p *page) error {
	rows, err := tx.QueryContext(ctx, s.queries[table].winners, ids)
	if err != nil {
		return fmt.Errorf("read winners: %w", err)
	}
	defer rows.Close()
	for rows.Next() {
		var id string
		var body []byte
		if err := rows.Scan(&id, &body); err != nil {
			return fmt.Errorf("read winner: %w", err)
		}
		if !p.listed[table+":"+id] {
			p.changes = append(p.changes, syncing.Change{Table: table, Row: body})
			p.listed[table+":"+id] = true
		}
	}
	if err := rows.Err(); err != nil {
		return fmt.Errorf("read winners: %w", err)
	}
	return nil
}
