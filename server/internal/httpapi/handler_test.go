package httpapi

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/EaeDave/suzu/server/internal/syncing"
)

const token = "test-token-0123456789"

// fakeBackend records what reached it and answers as told.
type fakeBackend struct {
	pingErr  error
	syncErr  error
	requests []syncing.Request
}

func (f *fakeBackend) Ping(context.Context) error { return f.pingErr }

func (f *fakeBackend) Sync(_ context.Context, req syncing.Request) (syncing.Response, error) {
	f.requests = append(f.requests, req)
	if f.syncErr != nil {
		return syncing.Response{}, f.syncErr
	}
	return syncing.Response{Rev: 7, Changes: []syncing.Change{}}, nil
}

func serve(t *testing.T, backend *fakeBackend, logs *bytes.Buffer, method, path, auth, body string) *http.Response {
	t.Helper()
	handler := New(backend, token, slog.New(slog.NewTextHandler(logs, nil)))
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
