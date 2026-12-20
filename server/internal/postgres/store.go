// Package postgres keeps the synced rows in Postgres and runs a sync against
// them: each row is kept only when it is newer than the stored one, and every
// change gets a rev from one sequence, the server's own order of changes, so
// a client asks "what changed since rev N" without trusting any clock.
package postgres

import (
	"context"
	"errors"
	"fmt"
	"strings"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/EaeDave/suzu/server/internal/syncing"
)

// syncLock serializes syncs (pg_advisory_xact_lock), so a rev handed out is
// committed before anyone reads past it. Any constant shared by every sync.
const syncLock = 7700726

var sqlTypes = map[syncing.Kind]string{syncing.Text: "TEXT", syncing.Int: "INTEGER", syncing.Real: "DOUBLE PRECISION"}

// Store is the synced data in Postgres.
type Store struct {
	pool    *pgxpool.Pool
	queries map[string]tableQueries
}

type tableQueries struct {
	upsert  string // the newer change wins; RETURNING rev when it did
	since   string // one SELECT of the UNION over rows past a rev
	winners string // stored rows by id, for refused senders
}

// Open connects to Postgres at url and checks the connection.
func Open(ctx context.Context, url string) (*Store, error) {
	pool, err := pgxpool.New(ctx, url)
	if err != nil {
		return nil, fmt.Errorf("open database: %w", err)
	}
	if err := pool.Ping(ctx); err != nil {
		pool.Close()
		return nil, fmt.Errorf("reach database: %w", err)
	}
	return &Store{pool: pool, queries: buildQueries()}, nil
}

// Close releases the connections.
func (s *Store) Close() { s.pool.Close() }

// Ping checks the database answers, for the health check.
func (s *Store) Ping(ctx context.Context) error { return s.pool.Ping(ctx) }

// Migrate creates what is missing; it runs on every start. The tables are the
// ones the first server (Node) made, so its data carries over.
func (s *Store) Migrate(ctx context.Context) error {
	statements := []string{
		"CREATE SEQUENCE IF NOT EXISTS suzu_rev",
		// The phones push reaches; the server's own, never synced.
		"CREATE TABLE IF NOT EXISTS devices (token TEXT PRIMARY KEY, updated_at TIMESTAMPTZ NOT NULL DEFAULT now())",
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
		defs = append(defs, "rev BIGINT NOT NULL")
		statements = append(statements,
			fmt.Sprintf("CREATE TABLE IF NOT EXISTS %s (%s)", t.Name, strings.Join(defs, ", ")),
			fmt.Sprintf("CREATE INDEX IF NOT EXISTS %s_rev ON %s (rev)", t.Name, t.Name))
	}
	for _, sql := range statements {
		if _, err := s.pool.Exec(ctx, sql); err != nil {
			return fmt.Errorf("migrate: %s: %w", sql, err)
		}
	}
	return nil
}

func rowJSON(t syncing.Table) string {
	pairs := make([]string, len(t.Columns))
	for i, c := range t.Columns {
		pairs[i] = fmt.Sprintf("'%s', %s", c.Name, c.Name)
	}
	return "json_build_object(" + strings.Join(pairs, ", ") + ")"
}

// buildQueries writes each table's SQL once. Table and column names come only
// from syncing.Tables; every value goes as a parameter.
func buildQueries() map[string]tableQueries {
	out := make(map[string]tableQueries, len(syncing.Tables()))
	for _, t := range syncing.Tables() {
		names := t.ColumnNames()
		marks := make([]string, len(names))
		updates := make([]string, 0, len(names))
		for i, name := range names {
			marks[i] = fmt.Sprintf("$%d", i+1)
			if name != syncing.ColumnID {
				updates = append(updates, name+" = excluded."+name)
			}
		}
		// On a tie the stored row stays, so sending the same change again
		// changes nothing.
		upsert := fmt.Sprintf("INSERT INTO %[1]s (%[2]s, rev) VALUES (%[3]s, nextval('suzu_rev')) "+
			"ON CONFLICT (id) DO UPDATE SET %[4]s, rev = nextval('suzu_rev') WHERE %[1]s.updated_at < excluded.updated_at RETURNING rev",
			t.Name, strings.Join(names, ", "), strings.Join(marks, ", "), strings.Join(updates, ", "))
		out[t.Name] = tableQueries{
			upsert:  upsert,
			since:   fmt.Sprintf("SELECT '%s' AS tbl, rev, id, %s AS row FROM %s WHERE rev > $1", t.Name, rowJSON(t), t.Name),
			winners: fmt.Sprintf("SELECT id, %s AS row FROM %s WHERE id = ANY($1)", rowJSON(t), t.Name),
		}
	}
	return out
}

// Sync applies the request's rows and answers with every row past its cursor
// that this request did not just write, plus the stored version of each row
// it refused, so the sender drops its losing copy. A cursor past the last rev
// handed out (the database was recreated or restored) starts over from 0.
func (s *Store) Sync(ctx context.Context, req syncing.Request) (resp syncing.Response, err error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return syncing.Response{}, fmt.Errorf("begin sync: %w", err)
	}
	defer func() {
		if err != nil {
			_ = tx.Rollback(ctx)
		}
	}()
	if _, err = tx.Exec(ctx, "SELECT pg_advisory_xact_lock($1)", syncLock); err != nil {
		return syncing.Response{}, fmt.Errorf("lock sync: %w", err)
	}
	lastRev, err := currentRev(ctx, tx)
	if err != nil {
		return syncing.Response{}, err
	}
	since := req.Since
	if since > lastRev {
		since = 0
	}
	written, refused, err := s.apply(ctx, tx, req.Rows)
	if err != nil {
		return syncing.Response{}, err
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
		latest, err := currentRev(ctx, tx)
		if err != nil {
			return syncing.Response{}, err
		}
		resp.Rev = max(latest, page.last)
	}
	if err = tx.Commit(ctx); err != nil {
		return syncing.Response{}, fmt.Errorf("commit sync: %w", err)
	}
	return resp, nil
}

// Rev is the last rev handed out, 0 before the first. A sync still running
// may hold it uncommitted; a sync started after this waits for that one.
func (s *Store) Rev(ctx context.Context) (int64, error) { return currentRev(ctx, s.pool) }

// AddDevice keeps a phone's push token (again: it refreshes the date).
func (s *Store) AddDevice(ctx context.Context, token string) error {
	if _, err := s.pool.Exec(ctx, "INSERT INTO devices (token) VALUES ($1) ON CONFLICT (token) DO UPDATE SET updated_at = now()", token); err != nil {
		return fmt.Errorf("add device: %w", err)
	}
	return nil
}

// RemoveDevice forgets a push token; an unknown one is no error.
func (s *Store) RemoveDevice(ctx context.Context, token string) error {
	if _, err := s.pool.Exec(ctx, "DELETE FROM devices WHERE token = $1", token); err != nil {
		return fmt.Errorf("remove device: %w", err)
	}
	return nil
}

// Devices lists every push token.
func (s *Store) Devices(ctx context.Context) ([]string, error) {
	rows, err := s.pool.Query(ctx, "SELECT token FROM devices")
	if err != nil {
		return nil, fmt.Errorf("list devices: %w", err)
	}
	tokens, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return nil, fmt.Errorf("list devices: %w", err)
	}
	return tokens, nil
}

// currentRev is the last rev handed out, 0 before the first.
func currentRev(ctx context.Context, q interface {
	QueryRow(context.Context, string, ...any) pgx.Row
}) (int64, error) {
	var last int64
	var called bool
	if err := q.QueryRow(ctx, "SELECT last_value, is_called FROM suzu_rev").Scan(&last, &called); err != nil {
		return 0, fmt.Errorf("read rev: %w", err)
	}
	if !called {
		return 0, nil
	}
	return last, nil
}

// rowKey names one stored version of a row: table, id and rev.
type rowKey struct {
	table, id string
	rev       int64
}

// apply writes each row that is newer than the stored one; it returns what
// was written and the rows refused.
func (s *Store) apply(ctx context.Context, tx pgx.Tx, rows []syncing.Row) (map[rowKey]bool, []syncing.Row, error) {
	written := make(map[rowKey]bool, len(rows))
	var refused []syncing.Row
	for _, row := range rows {
		var rev int64
		err := tx.QueryRow(ctx, s.queries[row.Table.Name].upsert, row.Values...).Scan(&rev)
		switch {
		case errors.Is(err, pgx.ErrNoRows):
			refused = append(refused, row)
		case err != nil:
			return nil, nil, fmt.Errorf("write %s %s: %w", row.Table.Name, row.ID(), err)
		default:
			written[rowKey{row.Table.Name, row.ID(), rev}] = true
		}
	}
	return written, refused, nil
}

type page struct {
	changes []syncing.Change
	listed  map[string]bool // "table:id" of each change
	more    bool
	last    int64 // rev of the last row read, or the cursor when none
}

// changesSince reads the rows past `since`, oldest change first, a page at a
// time, leaving out the versions this request wrote (the sender has them).
func (s *Store) changesSince(ctx context.Context, tx pgx.Tx, since int64, written map[rowKey]bool) (page, error) {
	parts := make([]string, len(syncing.Tables()))
	for i, t := range syncing.Tables() {
		parts[i] = s.queries[t.Name].since
	}
	sql := fmt.Sprintf("%s ORDER BY rev LIMIT %d", strings.Join(parts, " UNION ALL "), syncing.Page+1)
	rows, err := tx.Query(ctx, sql, since)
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
func (s *Store) addWinners(ctx context.Context, tx pgx.Tx, refused []syncing.Row, p *page) error {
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
		rows, err := tx.Query(ctx, s.queries[t.Name].winners, ids)
		if err != nil {
			return fmt.Errorf("read winners: %w", err)
		}
		for rows.Next() {
			var id string
			var body []byte
			if err := rows.Scan(&id, &body); err != nil {
				rows.Close()
				return fmt.Errorf("read winner: %w", err)
			}
			if !p.listed[t.Name+":"+id] {
				p.changes = append(p.changes, syncing.Change{Table: t.Name, Row: body})
				p.listed[t.Name+":"+id] = true
			}
		}
		rows.Close()
		if err := rows.Err(); err != nil {
			return fmt.Errorf("read winners: %w", err)
		}
	}
	return nil
}
