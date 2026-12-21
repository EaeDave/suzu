package httpapi

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/EaeDave/suzu/server/internal/releases"
	"github.com/EaeDave/suzu/server/internal/syncing"
)

const token = "test-token-0123456789"

// fakeBackend records what reached it and answers as told. A sync with rows
// moves rev by one.
type fakeBackend struct {
	mu       sync.Mutex
	pingErr  error
	syncErr  error
	requests []syncing.Request
	rev      int64
	devices  []string // "POST token" or "DELETE token"
}

func (f *fakeBackend) Ping(context.Context) error { return f.pingErr }

func (f *fakeBackend) Sync(_ context.Context, req syncing.Request) (syncing.Response, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.requests = append(f.requests, req)
	if f.syncErr != nil {
		return syncing.Response{}, f.syncErr
	}
	if len(req.Rows) > 0 {
		f.rev++
		return syncing.Response{Rev: f.rev, Changes: []syncing.Change{}, Wrote: true}, nil
	}
	return syncing.Response{Rev: 7, Changes: []syncing.Change{}}, nil
}

func (f *fakeBackend) Rev(context.Context) (int64, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.rev, nil
}

func (f *fakeBackend) AddDevice(_ context.Context, token string) error {
	f.devices = append(f.devices, "POST "+token)
	return nil
}

func (f *fakeBackend) RemoveDevice(_ context.Context, token string) error {
	f.devices = append(f.devices, "DELETE "+token)
	return nil
}

// countPush counts the pushes asked for.
type countPush struct{ n atomic.Int32 }

func (c *countPush) Push() { c.n.Add(1) }

func serve(t *testing.T, backend *fakeBackend, logs *bytes.Buffer, method, path, auth, body string) *http.Response {
	t.Helper()
	handler := New(backend, Options{Token: token, Log: slog.New(slog.NewTextHandler(logs, nil))})
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	if auth != "" {
		req.Header.Set("Authorization", auth)
	}
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	return rec.Result()
}

func readBody(t *testing.T, resp *http.Response) string {
	t.Helper()
	data, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	return string(data)
}

func TestHealth(t *testing.T) {
	var logs bytes.Buffer
	if resp := serve(t, &fakeBackend{}, &logs, "GET", "/health", "", ""); resp.StatusCode != 200 || readBody(t, resp) != `{"ok":true}` {
		t.Fatalf("health without a token: got %d", resp.StatusCode)
	}
	if resp := serve(t, &fakeBackend{pingErr: errors.New("down")}, &logs, "GET", "/health", "", ""); resp.StatusCode != 503 {
		t.Fatalf("health with the database down: got %d, want 503", resp.StatusCode)
	}
	if resp := serve(t, &fakeBackend{}, &logs, "GET", "/nope", "", ""); resp.StatusCode != 404 || readBody(t, resp) != `{"error":"not found"}` {
		t.Fatalf("unknown path: got %d", resp.StatusCode)
	}
}

func TestSyncRefusesWithoutTheToken(t *testing.T) {
	for _, auth := range []string{"", "Bearer", "Bearer ", "Bearer wrong", "Bearer " + token + "x", "Basic " + token, token} {
		backend := &fakeBackend{}
		var logs bytes.Buffer
		resp := serve(t, backend, &logs, "POST", "/sync", auth, `{"since":0}`)
		if resp.StatusCode != 401 || readBody(t, resp) != "" {
			t.Errorf("auth %q: got %d, want 401 with no body", auth, resp.StatusCode)
		}
		if len(backend.requests) != 0 {
			t.Errorf("auth %q reached the backend", auth)
		}
	}
	var logs bytes.Buffer
	if resp := serve(t, &fakeBackend{}, &logs, "GET", "/sync", "", ""); resp.StatusCode != 401 {
		t.Errorf("GET /sync without a token: got %d, want 401 before the method is checked", resp.StatusCode)
	}
	if resp := serve(t, &fakeBackend{}, &logs, "GET", "/sync", "Bearer "+token, ""); resp.StatusCode != 405 {
		t.Errorf("GET /sync with the token: got %d, want 405", resp.StatusCode)
	}
}

func TestSyncPassesACheckedRequest(t *testing.T) {
	backend := &fakeBackend{}
	var logs bytes.Buffer
	resp := serve(t, backend, &logs, "POST", "/sync", "Bearer "+token, `{"since":4}`)
	if resp.StatusCode != 200 {
		t.Fatalf("got %d: %s", resp.StatusCode, readBody(t, resp))
	}
	if got := readBody(t, resp); got != `{"rev":7,"more":false,"changes":[]}` {
		t.Fatalf("answer is %s", got)
	}
	if len(backend.requests) != 1 || backend.requests[0].Since != 4 {
		t.Fatalf("backend got %+v", backend.requests)
	}
}

// Only an app that says another version hears of the newest release.
func TestSyncBringsTheNewestRelease(t *testing.T) {
	var latest *releases.Release
	h := New(&fakeBackend{}, Options{Token: token, Log: slog.New(slog.NewTextHandler(io.Discard, nil)), Release: func() *releases.Release { return latest }})
	ask := func(path string) string {
		req := httptest.NewRequest("POST", path, strings.NewReader(`{"since":4}`))
		req.Header.Set("Authorization", "Bearer "+token)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		return rec.Body.String()
	}
	const plain = `{"rev":7,"more":false,"changes":[]}`
	if got := ask("/sync?app=0.1.5"); got != plain {
		t.Errorf("before GitHub answered: %s", got)
	}
	latest = &releases.Release{Tag: "v0.1.6", HTMLURL: "h", Body: "- a", Assets: []releases.Asset{{Name: "suzu.apk", URL: "u"}}}
	want := `{"rev":7,"more":false,"changes":[],"release":{"tag_name":"v0.1.6","html_url":"h","body":"- a","assets":[{"name":"suzu.apk","browser_download_url":"u"}]}}`
	if got := ask("/sync?app=0.1.5"); got != want {
		t.Errorf("an older app got %s", got)
	}
	for _, path := range []string{"/sync", "/sync?app=0.1.6"} {
		if got := ask(path); got != plain {
			t.Errorf("%s got %s", path, got)
		}
	}
}

func TestSyncBadRequests(t *testing.T) {
	var logs bytes.Buffer
	big := `{"since":0,"pad":"` + strings.Repeat("x", MaxBody) + `"}`
	for body, fragment := range map[string]string{"{": "not JSON", `{"since":-1}`: "since", big: "over"} {
		backend := &fakeBackend{}
		resp := serve(t, backend, &logs, "POST", "/sync", "Bearer "+token, body)
		var answer struct{ Error string }
		_ = json.Unmarshal([]byte(readBody(t, resp)), &answer)
		if resp.StatusCode != 400 || !strings.Contains(answer.Error, fragment) {
			t.Errorf("got %d %q, want 400 naming %q", resp.StatusCode, answer.Error, fragment)
		}
		if len(backend.requests) != 0 {
			t.Errorf("a bad request reached the backend")
		}
	}
}

func TestSyncFailureHidesDetails(t *testing.T) {
	var logs bytes.Buffer
	resp := serve(t, &fakeBackend{syncErr: errors.New("password authentication failed for user suzu")}, &logs, "POST", "/sync", "Bearer "+token, "{}")
	if body := readBody(t, resp); resp.StatusCode != 500 || body != `{"error":"internal error"}` {
		t.Fatalf("got %d %s, want 500 with a fixed message", resp.StatusCode, body)
	}
	if !strings.Contains(logs.String(), "password authentication failed") {
		t.Fatalf("the cause belongs in the log: %s", logs.String())
	}
	if strings.Contains(logs.String(), token) {
		t.Fatal("the token leaked into the log")
	}
}

func TestNewRoutesRefuseWithoutTheToken(t *testing.T) {
	var logs bytes.Buffer
	for _, r := range []struct{ method, path string }{{"GET", "/sync/wait?rev=0"}, {"POST", "/devices"}, {"DELETE", "/devices"}, {"GET", "/config"}, {"PUT", "/config"}} {
		backend := &fakeBackend{}
		resp := serve(t, backend, &logs, r.method, r.path, "Bearer wrong", `{"token":"abc"}`)
		if resp.StatusCode != 401 || readBody(t, resp) != "" {
			t.Errorf("%s %s with a wrong token: got %d, want 401 with no body", r.method, r.path, resp.StatusCode)
		}
		if len(backend.devices) != 0 {
			t.Errorf("%s %s reached the backend", r.method, r.path)
		}
	}
}

func TestSyncWaitBadRev(t *testing.T) {
	var logs bytes.Buffer
	for _, path := range []string{"/sync/wait", "/sync/wait?rev=", "/sync/wait?rev=-1", "/sync/wait?rev=x"} {
		if resp := serve(t, &fakeBackend{}, &logs, "GET", path, "Bearer "+token, ""); resp.StatusCode != 400 {
			t.Errorf("%s: got %d, want 400", path, resp.StatusCode)
		}
	}
	if resp := serve(t, &fakeBackend{}, &logs, "POST", "/sync/wait?rev=0", "Bearer "+token, ""); resp.StatusCode != 405 {
		t.Errorf("POST /sync/wait: got %d, want 405", resp.StatusCode)
	}
}

func TestSyncWait(t *testing.T) {
	backend := &fakeBackend{rev: 3}
	pushes := &countPush{}
	handler := New(backend, Options{Token: token, Log: slog.New(slog.NewTextHandler(io.Discard, nil)), Push: pushes, Wait: 300 * time.Millisecond})
	server := httptest.NewServer(handler)
	defer server.Close()
	call := func(method, path, body string) (int, string) {
		req, _ := http.NewRequest(method, server.URL+path, strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+token)
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Error(err)
			return 0, ""
		}
		defer resp.Body.Close()
		data, _ := io.ReadAll(resp.Body)
		return resp.StatusCode, string(data)
	}

	for _, rev := range []string{"2", "9"} {
		if code, body := call("GET", "/sync/wait?rev="+rev, ""); code != 200 || body != `{"rev":3}` {
			t.Errorf("a client at rev %s: got %d %s, want 200 {\"rev\":3} at once", rev, code, body)
		}
	}
	start := time.Now()
	if code, _ := call("GET", "/sync/wait?rev=3", ""); code != 204 || time.Since(start) < 300*time.Millisecond {
		t.Errorf("nothing new: got %d after %s, want 204 after the wait", code, time.Since(start))
	}
	// A sync with no rows wakes nobody and pushes nothing.
	call("POST", "/sync", `{"since":3}`)
	if pushes.n.Load() != 0 {
		t.Errorf("a sync writing nothing pushed")
	}

	row := `{"id":"h-1:2026-12-17","habit_id":"h-1","day":"2026-12-17","amount":2.5,"goal":12,"updated_at":"2026-12-17T10:00:00.000Z","deleted_at":null}`
	answered := make(chan string)
	go func() {
		code, body := call("GET", "/sync/wait?rev=3", "")
		answered <- fmt.Sprint(code, " ", body)
	}()
	time.Sleep(50 * time.Millisecond)
	start = time.Now()
	call("POST", "/sync", `{"since":3,"changes":[{"table":"habit_logs","row":`+row+`}]}`)
	if got := <-answered; got != `200 {"rev":4}` || time.Since(start) > 200*time.Millisecond {
		t.Errorf("a wait while another client writes: got %s after %s, want 200 {\"rev\":4} at once", got, time.Since(start))
	}
	if n := pushes.n.Load(); n != 1 {
		t.Errorf("a sync writing rows pushed %d times, want 1", n)
	}

	go func() {
		code, _ := call("GET", "/sync/wait?rev=4", "")
		answered <- fmt.Sprint(code)
	}()
	time.Sleep(50 * time.Millisecond)
	handler.Close()
	if got := <-answered; got != "204" {
		t.Errorf("a wait on shutdown: got %s, want 204", got)
	}
}

func TestDevices(t *testing.T) {
	var logs bytes.Buffer
	backend := &fakeBackend{}
	for _, method := range []string{"POST", "DELETE"} {
		if resp := serve(t, backend, &logs, method, "/devices", "Bearer "+token, `{"token":"fcm-1"}`); resp.StatusCode != 204 {
			t.Errorf("%s /devices: got %d, want 204", method, resp.StatusCode)
		}
	}
	if strings.Join(backend.devices, ",") != "POST fcm-1,DELETE fcm-1" {
		t.Errorf("backend got %v", backend.devices)
	}
	for _, body := range []string{"", "{", `{"token":""}`, `{"token":7}`, `{"token":"` + strings.Repeat("x", 4097) + `"}`} {
		if resp := serve(t, &fakeBackend{}, &logs, "POST", "/devices", "Bearer "+token, body); resp.StatusCode != 400 {
			t.Errorf("body %.40q: got %d, want 400", body, resp.StatusCode)
		}
	}
	if resp := serve(t, &fakeBackend{}, &logs, "GET", "/devices", "Bearer "+token, ""); resp.StatusCode != 405 {
		t.Errorf("GET /devices: got %d, want 405", resp.StatusCode)
	}
}

func TestConfig(t *testing.T) {
	var logs bytes.Buffer
	if resp := serve(t, &fakeBackend{}, &logs, "GET", "/config", "Bearer "+token, ""); resp.StatusCode != 200 || readBody(t, resp) != `{"push":null}` {
		t.Errorf("push off: got %d", resp.StatusCode)
	}
	handler := New(&fakeBackend{}, Options{Token: token, Log: slog.New(slog.NewTextHandler(io.Discard, nil)),
		PushClient: &PushClient{ProjectID: "p", AppID: "a", APIKey: "k", SenderID: "s"}})
	req := httptest.NewRequest("GET", "/config", nil)
	req.Header.Set("Authorization", "Bearer "+token)
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if got := rec.Body.String(); got != `{"push":{"projectId":"p","appId":"a","apiKey":"k","senderId":"s"}}` {
		t.Errorf("push on: got %s", got)
	}
}
