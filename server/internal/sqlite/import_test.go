package sqlite_test

import (
	"fmt"
	"os"
	"strings"
	"testing"

	"github.com/jackc/pgx/v5"

	"github.com/EaeDave/suzu/server/internal/syncing"
	"github.com/EaeDave/suzu/server/internal/testdb"
)

// oldPostgres builds, in the throwaway Postgres at SUZU_TEST_POSTGRES_URL,
// the tables the Postgres server kept, and returns a connection to it. Run
// with a container, e.g.:
//
//	docker run -d --name pg -e POSTGRES_PASSWORD=test -p 127.0.0.1:55432:5432 postgres:17-alpine
//	SUZU_TEST_THROWAWAY=1 SUZU_TEST_POSTGRES_URL=postgres://postgres:test@127.0.0.1:55432/postgres go test ./internal/sqlite -run Import
func oldPostgres(t *testing.T) (*pgx.Conn, string) {
	t.Helper()
	url := os.Getenv("SUZU_TEST_POSTGRES_URL")
	if url == "" {
		t.Skip("no SUZU_TEST_POSTGRES_URL: the import from Postgres needs one (see oldPostgres)")
	}
	// The wipe below must never reach a real database.
	if os.Getenv("SUZU_TEST_THROWAWAY") != "1" {
		t.Fatal("SUZU_TEST_POSTGRES_URL is set without SUZU_TEST_THROWAWAY=1")
	}
	pg, err := pgx.Connect(ctx, url)
	if err != nil {
		t.Fatalf("connect: %v", err)
	}
	t.Cleanup(func() { _ = pg.Close(ctx) })
	types := map[syncing.Kind]string{syncing.Text: "TEXT", syncing.Int: "INTEGER", syncing.Real: "DOUBLE PRECISION"}
	statements := []string{
		"DROP SCHEMA public CASCADE", "CREATE SCHEMA public",
		"CREATE SEQUENCE suzu_rev",
		"CREATE TABLE devices (token TEXT PRIMARY KEY, updated_at TIMESTAMPTZ NOT NULL DEFAULT now())",
	}
	for _, tb := range syncing.Tables() {
		if tb.Name == "custom_holidays" || tb.Name == "bell_seen" {
			continue // the Postgres version never had it
		}
		defs := []string{}
		for _, c := range tb.Columns {
			defs = append(defs, c.Name+" "+types[c.Kind])
		}
		statements = append(statements, fmt.Sprintf("CREATE TABLE %s (%s, rev BIGINT NOT NULL, PRIMARY KEY (id))", tb.Name, strings.Join(defs, ", ")))
	}
	for _, s := range statements {
		if _, err := pg.Exec(ctx, s); err != nil {
			t.Fatalf("%s: %v", s, err)
		}
	}
	return pg, url
}

func TestImportPostgresKeepsRowsRevsAndDevices(t *testing.T) {
	pg, url := oldPostgres(t)
	stamp := "2026-12-17T10:00:00.000Z"
	inserts := []string{
		"INSERT INTO lists (id, name, color, position, created_at, updated_at, rev) VALUES ('l-1', 'Contas', 'red', 1, '" + stamp + "', '" + stamp + "', nextval('suzu_rev'))",
		"INSERT INTO tasks (id, title, day, important, created_at, wont_do, list_id, updated_at, rev) VALUES ('t-1', 'Pagar luz', '2026-12-20', 1, '" + stamp + "', 0, 'l-1', '" + stamp + "', nextval('suzu_rev'))",
		"INSERT INTO habit_logs (id, habit_id, day, amount, goal, updated_at, rev) VALUES ('h-1:2026-12-17', 'h-1', '2026-12-17', 2.5, 12, '" + stamp + "', nextval('suzu_rev'))",
		// A refused write drew numbers too: devices may hold rev 5 as their cursor.
		"SELECT setval('suzu_rev', 5)",
		"INSERT INTO devices (token) VALUES ('phone-1')",
	}
	for _, s := range inserts {
		if _, err := pg.Exec(ctx, s); err != nil {
			t.Fatalf("%s: %v", s, err)
		}
	}

	store := testdb.Open(t)
	copied, err := store.ImportPostgres(ctx, url)
	if err != nil || !copied {
		t.Fatalf("import into an empty store: copied %v, %v", copied, err)
	}
	all := doSync(t, store, 0)
	got := map[string]map[string]any{}
	for _, c := range rowsOf(t, all) {
		got[c.Table] = c.Row
	}
	if all.Rev != 5 || len(got) != 3 || got["tasks"]["title"] != "Pagar luz" || got["tasks"]["important"] != float64(1) ||
		got["tasks"]["list_id"] != "l-1" || got["habit_logs"]["amount"] != 2.5 || got["lists"]["position"] != float64(1) {
		t.Fatalf("after the import: rev %d, rows %v", all.Rev, got)
	}
	if caughtUp := doSync(t, store, 5); len(caughtUp.Changes) != 0 || caughtUp.Rev != 5 {
		t.Fatalf("a device at the old rev must get nothing again, got %d rows at rev %d", len(caughtUp.Changes), caughtUp.Rev)
	}
	if next := doSync(t, store, 5, change{"tasks", task(map[string]any{"id": "t-new"})}).Rev; next != 6 {
		t.Fatalf("the first change after the import got rev %d, want 6", next)
	}
	devices, err := store.Devices(ctx)
	if err != nil || len(devices) != 1 || devices[0] != "phone-1" {
		t.Fatalf("devices: %v, %v", devices, err)
	}

	if _, err := pg.Exec(ctx, "INSERT INTO tasks (id, title, day, important, created_at, wont_do, updated_at, rev) VALUES ('t-2', 'Late', '2026-12-20', 0, '"+stamp+"', 0, '"+stamp+"', nextval('suzu_rev'))"); err != nil {
		t.Fatal(err)
	}
	copied, err = store.ImportPostgres(ctx, url)
	if err != nil || copied {
		t.Fatalf("a second import must leave a used store alone: copied %v, %v", copied, err)
	}
	if rows := doSync(t, store, 0); len(rows.Changes) != 4 {
		t.Fatalf("after the second import: %d rows, want the 4 of before", len(rows.Changes))
	}
}
