package httpapi_test

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/EaeDave/suzu/server/internal/httpapi"
	"github.com/EaeDave/suzu/server/internal/push"
	"github.com/EaeDave/suzu/server/internal/testdb"
)

var discard = slog.New(slog.NewTextHandler(io.Discard, nil))

// call sends one authorized request and returns the status and body.
func call(t *testing.T, method, url, body string) (int, string) {
	t.Helper()
	req, _ := http.NewRequest(method, url, strings.NewReader(body))
	req.Header.Set("Authorization", "Bearer tok")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Error(err)
		return 0, ""
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, string(data)
}

const habitRow = `{"id":"h-1:2026-12-17","habit_id":"h-1","day":"2026-12-17","amount":2.5,"goal":12,"updated_at":"2026-12-17T10:00:00.000Z","deleted_at":null}`

// Two clients: one waits, the other writes; the wait answers at once.
func TestWaitWakesOnAnotherClientsSync(t *testing.T) {
	store := testdb.Open(t)
	server := httptest.NewServer(httpapi.New(store, httpapi.Options{Token: "tok", Log: discard, Wait: 400 * time.Millisecond}))
	defer server.Close()

	if code, _ := call(t, "GET", server.URL+"/sync/wait?rev=0", ""); code != 204 {
		t.Fatalf("an empty server: got %d, want 204 after the wait", code)
	}
	answered := make(chan string, 1)
	go func() {
		code, body := call(t, "GET", server.URL+"/sync/wait?rev=0", "")
		answered <- fmt.Sprint(code, " ", body)
	}()
	time.Sleep(100 * time.Millisecond)
	start := time.Now()
	if code, body := call(t, "POST", server.URL+"/sync", `{"since":0,"changes":[{"table":"habit_logs","row":`+habitRow+`}]}`); code != 200 {
		t.Fatalf("sync: %d %s", code, body)
	}
	if got := <-answered; got != `200 {"rev":1}` || time.Since(start) > 300*time.Millisecond {
		t.Fatalf("the waiting client got %s after %s, want 200 {\"rev\":1} at once", got, time.Since(start))
	}
	if code, body := call(t, "GET", server.URL+"/sync/wait?rev=0", ""); code != 200 || body != `{"rev":1}` {
		t.Fatalf("a client behind: got %d %s, want 200 at once", code, body)
	}
	if code, _ := call(t, "GET", server.URL+"/sync/wait?rev=1", ""); code != 204 {
		t.Fatalf("a client up to date: got %d, want 204", code)
	}
}

// A sync that writes pushes to every registered phone; FCM's refused token
// is forgotten, the others stay.
func TestPushAfterSync(t *testing.T) {
	store := testdb.Open(t)
	sent := make(chan string, 4)
	fcm := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var m struct {
			Message struct {
				Token string
				Data  map[string]string
			}
		}
		_ = json.NewDecoder(r.Body).Decode(&m)
		sent <- m.Message.Token + " " + m.Message.Data["t"]
		if m.Message.Token == "gone" {
			w.WriteHeader(404)
			_, _ = w.Write([]byte(`{"error":{"code":404,"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}`))
			return
		}
		_, _ = w.Write([]byte(`{}`))
	}))
	defer fcm.Close()
	server := httptest.NewServer(httpapi.New(store, httpapi.Options{Token: "tok", Log: discard, Push: push.New(fcm.Client(), fcm.URL, store, discard)}))
	defer server.Close()

	for _, token := range []string{"kept", "gone", "dropped", "kept"} {
		if code, _ := call(t, "POST", server.URL+"/devices", `{"token":"`+token+`"}`); code != 204 {
			t.Fatalf("POST /devices %s: got %d", token, code)
		}
	}
	if code, _ := call(t, "DELETE", server.URL+"/devices", `{"token":"dropped"}`); code != 204 {
		t.Fatalf("DELETE /devices: got %d", code)
	}
	call(t, "POST", server.URL+"/sync", `{"since":0}`)
	call(t, "POST", server.URL+"/sync", `{"since":0,"changes":[{"table":"habit_logs","row":`+habitRow+`}]}`)

	var got []string
	for range 2 {
		select {
		case s := <-sent:
			got = append(got, s)
		case <-time.After(5 * time.Second):
			t.Fatalf("FCM got only %v", got)
		}
	}
	slices.Sort(got)
	if !slices.Equal(got, []string{"gone sync", "kept sync"}) {
		t.Fatalf("FCM got %v, want one message per device, only for the sync that wrote", got)
	}
	deadline := time.Now().Add(5 * time.Second)
	for {
		tokens, err := store.Devices(context.Background())
		if err != nil {
			t.Fatal(err)
		}
		if slices.Equal(tokens, []string{"kept"}) {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("devices are %v, want [kept]", tokens)
		}
		time.Sleep(20 * time.Millisecond)
	}
	select {
	case s := <-sent:
		t.Fatalf("an extra message: %s", s)
	default:
	}
}

// The whole server over HTTP against Postgres: the JSON the plugin reads.
func TestSyncOverHTTP(t *testing.T) {
	store := testdb.Open(t)
	server := httptest.NewServer(httpapi.New(store, httpapi.Options{Token: "tok", Log: discard}))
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

	// A batch with one bad row stores none of it.
	good := strings.Replace(row, "h-1:2026-12-17", "h-1:2026-12-18", 1)
	bad := strings.Replace(row, `"amount":2.5`, `"amount":"muito"`, 1)
	req, _ := http.NewRequest("POST", server.URL+"/sync", bytes.NewBufferString(`{"changes":[{"table":"habit_logs","row":`+good+`},{"table":"habit_logs","row":`+bad+`}]}`))
	req.Header.Set("Authorization", "Bearer tok")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 400 {
		t.Fatalf("a batch with a bad row got %d, want 400", resp.StatusCode)
	}
	if got := post(`{"since":1}`); got != `{"rev":1,"more":false,"changes":[]}` {
		t.Fatalf("the good row of a refused batch was stored: %s", got)
	}
}
