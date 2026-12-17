// Package testdb gives tests a fresh Store on the throwaway Postgres that
// test/run.sh starts. Without that database the tests that need it skip.
package testdb

import (
	"context"
	"os"
	"testing"

	"github.com/jackc/pgx/v5"

	"github.com/EaeDave/suzu/server/internal/postgres"
)

// Open wipes the test database and returns a migrated Store on it.
func Open(t *testing.T) *postgres.Store {
	t.Helper()
	url := os.Getenv("TEST_DATABASE_URL")
	if url == "" {
		t.Skip("no TEST_DATABASE_URL: run test/run.sh for the tests that need Postgres")
	}
	// The wipe below must never reach a real database.
	if os.Getenv("SUZU_TEST_THROWAWAY") != "1" {
		t.Fatal("TEST_DATABASE_URL is set without SUZU_TEST_THROWAWAY=1: run the tests through test/run.sh")
	}
	ctx := context.Background()
	conn, err := pgx.Connect(ctx, url)
	if err != nil {
		t.Fatalf("connect to the test database: %v", err)
	}
	if _, err := conn.Exec(ctx, "DROP SCHEMA public CASCADE; CREATE SCHEMA public"); err != nil {
		t.Fatalf("wipe the test database: %v", err)
	}
	_ = conn.Close(ctx)
	store, err := postgres.Open(ctx, url)
	if err != nil {
		t.Fatalf("open the store: %v", err)
	}
	t.Cleanup(store.Close)
	if err := store.Migrate(ctx); err != nil {
		t.Fatalf("migrate: %v", err)
	}
	return store
}
