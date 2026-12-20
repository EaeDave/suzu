package push

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"
)

// Pushes asked for while a round is out make one more round, not one each.
func TestPushCoalesces(t *testing.T) {
	release := make(chan struct{})
	arrived := make(chan struct{}, 10)
	fcm := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		arrived <- struct{}{}
		<-release
		_, _ = w.Write([]byte(`{}`))
	}))
	defer fcm.Close()
	sender := New(fcm.Client(), fcm.URL, &fakeDevices{tokens: []string{"ok"}}, slog.New(slog.NewTextHandler(io.Discard, nil)))

	sender.Push()
	<-arrived // the first round is stuck at FCM
	for range 5 {
		sender.Push()
	}
	release <- struct{}{}
	<-arrived // exactly one more round
	release <- struct{}{}
	select {
	case <-arrived:
		t.Fatal("a third round ran: pushes during a round must make only one more")
	case <-time.After(300 * time.Millisecond):
	}
	sender.mu.Lock()
	running := sender.running
	sender.mu.Unlock()
	if running {
		t.Fatal("the sender still counts a round out")
	}
	sender.Push()
	select {
	case <-arrived:
		release <- struct{}{}
	case <-time.After(5 * time.Second):
		t.Fatal("a push after the rounds ended sent nothing")
	}
}

type fakeDevices struct {
	mu      sync.Mutex
	tokens  []string
	removed []string
}

func (f *fakeDevices) Devices(context.Context) ([]string, error) { return f.tokens, nil }

func (f *fakeDevices) RemoveDevice(_ context.Context, token string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.removed = append(f.removed, token)
	return nil
}

// fcmAnswers is what the fake FCM answers each token.
var fcmAnswers = map[string]struct {
	status int
	body   string
}{
	"ok":   {200, `{"name":"projects/p/messages/1"}`},
	"gone": {404, `{"error":{"code":404,"message":"Requested entity was not found.","status":"NOT_FOUND","details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}`},
	"bad": {400, `{"error":{"code":400,"message":"The registration token is not a valid FCM registration token","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"INVALID_ARGUMENT"},` +
		`{"@type":"type.googleapis.com/google.rpc.BadRequest","fieldViolations":[{"field":"message.token","description":"Invalid registration token"}]}]}}`},
	// Our own message refused: the token is not to blame.
	"payload": {400, `{"error":{"code":400,"message":"Invalid value at 'message.android.ttl'","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.BadRequest","fieldViolations":[{"field":"message.android.ttl"}]}]}}`},
	"down":    {503, `{"error":{"code":503,"status":"UNAVAILABLE","details":[{"errorCode":"UNAVAILABLE"}]}}`},
}

func TestSend(t *testing.T) {
	var mu sync.Mutex
	var bodies []string
	fcm := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		data, _ := io.ReadAll(r.Body)
		var m struct{ Message struct{ Token string } }
		_ = json.Unmarshal(data, &m)
		mu.Lock()
		bodies = append(bodies, string(data))
		mu.Unlock()
		answer := fcmAnswers[m.Message.Token]
		w.WriteHeader(answer.status)
		_, _ = w.Write([]byte(answer.body))
	}))
	defer fcm.Close()

	devices := &fakeDevices{tokens: []string{"ok", "gone", "bad", "payload", "down"}}
	var logs bytes.Buffer
	New(fcm.Client(), fcm.URL, devices, slog.New(slog.NewTextHandler(&logs, nil))).Send(context.Background())

	if !slices.Equal(devices.removed, []string{"gone", "bad"}) {
		t.Errorf("removed %v, want only the tokens FCM refused", devices.removed)
	}
	if len(bodies) != 5 {
		t.Fatalf("FCM got %d messages, want 5", len(bodies))
	}
	want := `{"message":{"token":"ok","data":{"t":"sync"},"android":{"priority":"HIGH","collapse_key":"sync","ttl":"3600s"}}}`
	if bodies[0] != want {
		t.Errorf("message is\n %s\nwant\n %s", bodies[0], want)
	}
	for _, fragment := range []string{"UNREGISTERED", "UNAVAILABLE", "message.android.ttl"} {
		if !strings.Contains(logs.String(), fragment) {
			t.Errorf("the log misses %s: %s", fragment, logs.String())
		}
	}
}
