package httpapi_test

import (
	"bytes"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/EaeDave/suzu/server/internal/httpapi"
	"github.com/EaeDave/suzu/server/internal/testdb"
)

// The whole server over HTTP against Postgres: the JSON the plugin reads.
func TestSyncOverHTTP(t *testing.T) {
	store := testdb.Open(t)
	server := httptest.NewServer(httpapi.New(store, "tok", slog.New(slog.NewTextHandler(io.Discard, nil))))
	defer server.Close()
	post := func(body string) string {
		t.Helper()
		req, _ := http.NewRequest("POST", server.URL+"/sync", bytes.NewBufferString(body))
		req.Header.Set("Authorization", "Bearer tok")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		data, _ := io.ReadAll(resp.Body)
		if resp.StatusCode != 200 {
			t.Fatalf("got %d: %s", resp.StatusCode, data)
		}
		return string(data)
	}
	if got := post(`{"since":0}`); got != `{"rev":0,"more":false,"changes":[]}` {
		t.Fatalf("an empty server answers %s", got)
	}
	row := `{"id":"h-1:2026-12-17","habit_id":"h-1","day":"2026-12-17","amount":2.5,"goal":12,"updated_at":"2026-12-17T10:00:00.000Z","deleted_at":null}`
	if got := post(`{"since":0,"changes":[{"table":"habit_logs","row":` + row + `}]}`); got != `{"rev":1,"more":false,"changes":[]}` {
		t.Fatalf("the sender gets %s", got)
	}
	want := `{"rev":1,"more":false,"changes":[{"table":"habit_logs","row":` + row + `}]}`
	if got := post(`{"since":0}`); got != want {
		t.Fatalf("another computer gets\n %s\nwant\n %s", got, want)
	}
}
