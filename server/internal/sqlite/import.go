package sqlite

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/EaeDave/suzu/server/internal/syncing"
)

// ImportPostgres copies everything from the Postgres an older server kept
// (url) into this store, every rev included: devices remember the last rev
// they got, and a server counting from 0 again would make them miss changes.
// It copies only into an empty store and says whether it did.
func (s *Store) ImportPostgres(ctx context.Context, url string) (copied bool, err error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, fmt.Errorf("begin import: %w", err)
	}
	defer func() {
		if !copied {
			_ = tx.Rollback()
		}
	}()
	var used bool
	if err := tx.QueryRowContext(ctx, "SELECT (SELECT rev FROM meta WHERE id = 1) > 0 OR EXISTS (SELECT 1 FROM devices)").Scan(&used); err != nil {
		return false, fmt.Errorf("check the database is empty: %w", err)
	}
	if used {
		return false, nil
	}

	pg, err := pgx.Connect(ctx, url)
	if err != nil {
		return false, fmt.Errorf("connect to Postgres: %w", err)
	}
	defer pg.Close(ctx)
	// One snapshot, so the rev read below covers every row copied.
	src, err := pg.BeginTx(ctx, pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly})
	if err != nil {
		return false, fmt.Errorf("begin reading Postgres: %w", err)
	}
	defer func() { _ = src.Rollback(ctx) }()

	// The sequence may be past every row (a refused write drew a number);
	// devices may hold that number as their cursor.
	var last int64
	var called bool
	if err := src.QueryRow(ctx, "SELECT last_value, is_called FROM suzu_rev").Scan(&last, &called); err != nil {
		return false, fmt.Errorf("read the Postgres rev: %w", err)
	}
	if !called {
		last = 0
	}
	for _, t := range syncing.Tables() {
		// Tables added after the Postgres version (custom_holidays, bell_seen) are not there.
		var present bool
		if err := src.QueryRow(ctx, "SELECT to_regclass($1) IS NOT NULL", t.Name).Scan(&present); err != nil {
			return false, fmt.Errorf("look for %s in Postgres: %w", t.Name, err)
		}
		if !present {
			continue
		}
		highest, err := s.copyTable(ctx, src, tx, t)
		if err != nil {
			return false, err
		}
		last = max(last, highest)
	}
	if err := copyDevices(ctx, src, tx); err != nil {
		return false, err
	}
	if _, err := tx.ExecContext(ctx, "UPDATE meta SET rev = ? WHERE id = 1", last); err != nil {
		return false, fmt.Errorf("write rev: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return false, fmt.Errorf("commit import: %w", err)
	}
	return true, nil
}

// copyTable copies one synced table and returns its highest rev.
func (s *Store) copyTable(ctx context.Context, src pgx.Tx, dst *sql.Tx, t syncing.Table) (int64, error) {
	columns := strings.Join(t.ColumnNames(), ", ") + ", rev"
	rows, err := src.Query(ctx, fmt.Sprintf("SELECT %s FROM %s", columns, t.Name))
	if err != nil {
		return 0, fmt.Errorf("read %s from Postgres: %w", t.Name, err)
	}
	defer rows.Close()
	var highest int64
	for rows.Next() {
		values, err := rows.Values()
		if err != nil {
			return 0, fmt.Errorf("read %s from Postgres: %w", t.Name, err)
		}
		if _, err := dst.ExecContext(ctx, s.queries[t.Name].insert, values...); err != nil {
			return 0, fmt.Errorf("copy %s: %w", t.Name, err)
		}
		highest = max(highest, values[len(values)-1].(int64))
	}
	if err := rows.Err(); err != nil {
		return 0, fmt.Errorf("read %s from Postgres: %w", t.Name, err)
	}
	return highest, nil
}

func copyDevices(ctx context.Context, src pgx.Tx, dst *sql.Tx) error {
	rows, err := src.Query(ctx, "SELECT token, updated_at FROM devices")
	if err != nil {
		return fmt.Errorf("read devices from Postgres: %w", err)
	}
	defer rows.Close()
	for rows.Next() {
		var token string
		var updated time.Time
		if err := rows.Scan(&token, &updated); err != nil {
			return fmt.Errorf("read devices from Postgres: %w", err)
		}
		if _, err := dst.ExecContext(ctx, "INSERT INTO devices (token, updated_at) VALUES (?, ?)", token, updated.UTC().Format(time.RFC3339Nano)); err != nil {
			return fmt.Errorf("copy devices: %w", err)
		}
	}
	if err := rows.Err(); err != nil {
		return fmt.Errorf("read devices from Postgres: %w", err)
	}
	return nil
}
