// Package testdb gives tests a fresh, migrated Store in a temporary file.
package testdb

import (
	"context"
	"path/filepath"
	"testing"

	"github.com/EaeDave/suzu/server/internal/sqlite"
)

// Open returns a migrated Store on a new database file, removed after the test.
func Open(t *testing.T) *sqlite.Store {
	t.Helper()
	ctx := context.Background()
	store, err := sqlite.Open(ctx, filepath.Join(t.TempDir(), "suzu.db"))
	if err != nil {
		t.Fatalf("open the store: %v", err)
	}
	t.Cleanup(store.Close)
	if err := store.Migrate(ctx); err != nil {
		t.Fatalf("migrate: %v", err)
	}
	return store
}
