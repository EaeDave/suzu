package sqlite_test

import (
	"context"
	"encoding/json"
	"fmt"
	"path/filepath"
	"sync"
	"testing"

	"github.com/EaeDave/suzu/server/internal/sqlite"
	"github.com/EaeDave/suzu/server/internal/syncing"
	"github.com/EaeDave/suzu/server/internal/testdb"
)

var ctx = context.Background()

var counter int

// task is a valid tasks row; extra overrides columns.
func task(extra map[string]any) map[string]any {
	counter++
	row := map[string]any{
		"id": fmt.Sprintf("t-%d", counter), "title": fmt.Sprintf("Tarefa %d", counter), "day": "2026-12-20", "important": 0,
		"done_at": nil, "time": nil, "repeat": nil, "created_at": "2026-12-17T10:00:00.000Z", "series_id": nil, "wont_do": 0,
		"reminders": nil, "list_id": nil, "icon": nil, "updated_at": "2026-12-17T10:00:00.000Z", "deleted_at": nil,
	}
	for k, v := range extra {
		row[k] = v
	}
	return row
}

type change struct {
	Table string         `json:"table"`
	Row   map[string]any `json:"row"`
}

// doSync runs one sync with the given rows through the request parser, as the
// HTTP side would.
func doSync(t *testing.T, store *sqlite.Store, since int64, changes ...change) syncing.Response {
	t.Helper()
	if changes == nil {
		changes = []change{}
	}
	body, err := json.Marshal(map[string]any{"since": since, "changes": changes})
	if err != nil {
		t.Fatal(err)
	}
	req, err := syncing.ParseRequest(body)
	if err != nil {
		t.Fatalf("request refused: %v", err)
	}
	resp, err := store.Sync(ctx, req)
	if err != nil {
		t.Fatalf("sync failed: %v", err)
	}
	return resp
}

func rowsOf(t *testing.T, resp syncing.Response) []change {
	t.Helper()
	out := make([]change, len(resp.Changes))
	for i, c := range resp.Changes {
		out[i].Table = c.Table
		if err := json.Unmarshal(c.Row, &out[i].Row); err != nil {
			t.Fatal(err)
		}
	}
	return out
}

func TestMigrateTwiceKeepsData(t *testing.T) {
	store := testdb.Open(t)
	doSync(t, store, 0, change{"tasks", task(nil)})
	if err := store.Migrate(ctx); err != nil {
		t.Fatalf("a restart migrates again: %v", err)
	}
	if got := doSync(t, store, 0); len(got.Changes) != 1 {
		t.Fatalf("got %d rows after a second migrate, want 1", len(got.Changes))
	}
}

func TestARestartKeepsRowsAndRev(t *testing.T) {
	// URI characters in the name must stay part of the file name.
	path := filepath.Join(t.TempDir(), "su zu#1?%.db")
	store, err := sqlite.Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	if err := store.Migrate(ctx); err != nil {
		t.Fatal(err)
	}
	rev := doSync(t, store, 0, change{"tasks", task(nil)}, change{"tasks", task(nil)}).Rev
	store.Close()

	again, err := sqlite.Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	defer again.Close()
	if err := again.Migrate(ctx); err != nil {
		t.Fatal(err)
	}
	if got := doSync(t, again, 0); len(got.Changes) != 2 || got.Rev != rev {
		t.Fatalf("after a restart: %d rows at rev %d, want 2 at %d", len(got.Changes), got.Rev, rev)
	}
	if next := doSync(t, again, rev, change{"tasks", task(nil)}).Rev; next != rev+1 {
		t.Fatalf("the next change after a restart got rev %d, want %d", next, rev+1)
	}
}

func TestAChangeReachesOthersNotTheSender(t *testing.T) {
	store := testdb.Open(t)
	start := doSync(t, store, 0).Rev
	row := task(map[string]any{"title": "Pagar luz", "important": 1})
	sent := doSync(t, store, start, change{"tasks", row})
	if len(sent.Changes) != 0 {
		t.Fatalf("the sender got its own row back: %v", rowsOf(t, sent))
	}
	other := doSync(t, store, start)
	got := rowsOf(t, other)
	if len(got) != 1 || got[0].Row["title"] != "Pagar luz" || got[0].Row["important"] != float64(1) || got[0].Row["time"] != nil {
		t.Fatalf("the other computer got %v", got)
	}
	if again := doSync(t, store, other.Rev); len(again.Changes) != 0 {
		t.Fatalf("after the cursor, rows came again: %v", rowsOf(t, again))
	}
}

func TestTheMostRecentChangeWins(t *testing.T) {
	store := testdb.Open(t)
	row := task(map[string]any{"title": "v1"})
	rev := doSync(t, store, 0, change{"tasks", row}).Rev
	newer := task(nil)
	for k, v := range row {
		newer[k] = v
	}
	newer["title"], newer["updated_at"] = "v2", "2026-12-17T11:00:00.000Z"
	current := doSync(t, store, rev, change{"tasks", newer}).Rev

	late := map[string]any{}
	for k, v := range row {
		late[k] = v
	}
	late["title"], late["updated_at"] = "v0", "2026-12-17T10:30:00.000Z"
	answer := rowsOf(t, doSync(t, store, current, change{"tasks", late}))
	if len(answer) != 1 || answer[0].Row["title"] != "v2" {
		t.Fatalf("the refused sender must learn the stored row, got %v", answer)
	}
	// The cursor may skip numbers (a refused write still draws one); the row
	// itself must not change again.
	doSync(t, store, current, change{"tasks", newer})
	if after := rowsOf(t, doSync(t, store, current)); len(after) != 0 {
		t.Fatalf("sending the same change again rewrote it: %v", after)
	}
}

func TestACursorPastTheServerStartsOver(t *testing.T) {
	store := testdb.Open(t)
	row := task(nil)
	rev := doSync(t, store, 0, change{"tasks", row}).Rev
	ahead := doSync(t, store, rev+5000)
	got := rowsOf(t, ahead)
	if len(got) != 1 || got[0].Row["id"] != row["id"] || ahead.Rev != rev {
		t.Fatalf("a cursor ahead must get every row and the real rev %d, got rev %d and %v", rev, ahead.Rev, got)
	}
}

func TestADeletionTravels(t *testing.T) {
	store := testdb.Open(t)
	row := task(nil)
	rev := doSync(t, store, 0, change{"tasks", row}).Rev
	row["deleted_at"], row["updated_at"] = "2026-12-17T12:00:00.000Z", "2026-12-17T12:00:00.000Z"
	doSync(t, store, rev, change{"tasks", row})
	got := rowsOf(t, doSync(t, store, rev))
	if len(got) != 1 || got[0].Row["deleted_at"] != "2026-12-17T12:00:00.000Z" {
		t.Fatalf("got %v, want the deleted row", got)
	}
}

func TestEveryTableKeepsItsValues(t *testing.T) {
	store := testdb.Open(t)
	stamp := "2026-12-17T10:00:00.000Z"
	changes := []change{
		{"lists", map[string]any{"id": "l-1", "name": "Contas", "color": "red", "position": float64(1), "created_at": stamp, "updated_at": stamp, "deleted_at": nil}},
		{"habits", map[string]any{"id": "h-1", "title": "Água", "icon": "water", "mode": "goal", "goal": float64(12), "unit": "copos", "step": 0.5,
			"days": "0,1,2,3,4,5,6", "position": float64(1), "archived_at": nil, "created_day": "2026-12-01", "created_at": stamp, "times_since": stamp, "updated_at": stamp, "deleted_at": nil}},
		{"habit_logs", map[string]any{"id": "h-1:2026-12-17", "habit_id": "h-1", "day": "2026-12-17", "amount": 2.5, "goal": float64(12), "updated_at": stamp, "deleted_at": nil}},
		{"habit_times", map[string]any{"id": "h-1:09:00", "habit_id": "h-1", "time": "09:00", "updated_at": stamp, "deleted_at": nil}},
		{"custom_holidays", map[string]any{"id": "c-1", "day": "2026-06-05", "name": "Ponte", "yearly": float64(0), "created_at": stamp, "updated_at": stamp, "deleted_at": nil}},
		{"bell_seen", map[string]any{"id": "bell", "at": stamp, "updated_at": stamp, "deleted_at": nil}},
	}
	doSync(t, store, 0, changes...)
	got := rowsOf(t, doSync(t, store, 0))
	if len(got) != len(changes) {
		t.Fatalf("got %d rows, want %d", len(got), len(changes))
	}
	for i, want := range changes {
		if got[i].Table != want.Table || fmt.Sprint(got[i].Row) != fmt.Sprint(want.Row) {
			t.Errorf("%s came back as %v, want %v", want.Table, got[i].Row, want.Row)
		}
	}
}

func TestALongHistoryComesAPageAtATime(t *testing.T) {
	store := testdb.Open(t)
	send := func(n int) {
		for sent := 0; sent < n; sent += syncing.MaxChanges {
			batch := make([]change, 0, syncing.MaxChanges)
			for i := sent; i < n && i < sent+syncing.MaxChanges; i++ {
				batch = append(batch, change{"tasks", task(nil)})
			}
			doSync(t, store, 0, batch...)
		}
	}
	send(syncing.Page)
	exact := doSync(t, store, 0)
	if exact.More || len(exact.Changes) != syncing.Page {
		t.Fatalf("exactly a page: more %v with %d rows, want false with %d", exact.More, len(exact.Changes), syncing.Page)
	}
	send(5)
	first := doSync(t, store, 0)
	second := doSync(t, store, first.Rev)
	if !first.More || len(first.Changes) != syncing.Page || second.More || len(second.Changes) != 5 {
		t.Fatalf("pages: %d (more %v) then %d (more %v), want %d then 5", len(first.Changes), first.More, len(second.Changes), second.More, syncing.Page)
	}
	if last := doSync(t, store, second.Rev); len(last.Changes) != 0 {
		t.Fatalf("after the last page, %d rows came again", len(last.Changes))
	}
}

func TestParallelSyncsLoseNothing(t *testing.T) {
	store := testdb.Open(t)
	const computers = 8
	requests := make([]syncing.Request, computers)
	for i := range requests {
		body, _ := json.Marshal(map[string]any{"since": 0, "changes": []change{{"tasks", task(nil)}}})
		req, err := syncing.ParseRequest(body)
		if err != nil {
			t.Fatal(err)
		}
		requests[i] = req
	}
	var wg sync.WaitGroup
	errs := make(chan error, computers)
	for _, req := range requests {
		wg.Go(func() {
			_, err := store.Sync(ctx, req)
			errs <- err
		})
	}
	wg.Wait()
	close(errs)
	for err := range errs {
		if err != nil {
			t.Fatalf("a parallel sync failed: %v", err)
		}
	}
	all := doSync(t, store, 0)
	if len(all.Changes) != computers || all.Rev != computers {
		t.Fatalf("got %d rows at rev %d, want %d at %d", len(all.Changes), all.Rev, computers, computers)
	}
}
