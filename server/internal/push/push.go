// Package push wakes the phones through Firebase Cloud Messaging (HTTP v1):
// a data message {"t":"sync"} that only says "sync now", never task data.
package push

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"sync"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/google"
)

// sendTimeout bounds one round of pushes to every device.
const sendTimeout = 30 * time.Second

// Devices is where the push tokens live.
type Devices interface {
	Devices(ctx context.Context) ([]string, error)
	RemoveDevice(ctx context.Context, token string) error
}

// Sender sends the wake-up to every device.
type Sender struct {
	client   *http.Client
	endpoint string
	devices  Devices
	log      *slog.Logger

	mu      sync.Mutex
	running bool // a round of sends is out
	again   bool // a push came during it: one more round after
}

// Endpoint is FCM's send URL for a project.
func Endpoint(projectID string) string {
	return "https://fcm.googleapis.com/v1/projects/" + projectID + "/messages:send"
}

// Client is an HTTP client that signs requests with the service account's
// OAuth token, refreshed as it expires.
func Client(serviceAccount []byte) (*http.Client, error) {
	// Background: the token refresh outlives any one request. Its own client
	// with a timeout: a stalled token endpoint must not hold oauth2's lock.
	ctx := context.WithValue(context.Background(), oauth2.HTTPClient, &http.Client{Timeout: 10 * time.Second})
	creds, err := google.CredentialsFromJSONWithType(ctx, serviceAccount, google.ServiceAccount, "https://www.googleapis.com/auth/firebase.messaging")
	if err != nil {
		// Not wrapped: the parse error may quote the key.
		return nil, fmt.Errorf("FIREBASE_SERVICE_ACCOUNT could not be read as a service account key")
	}
	client := oauth2.NewClient(ctx, creds.TokenSource)
	client.Timeout = 10 * time.Second
	return client, nil
}

// New returns a Sender posting to endpoint with client.
func New(client *http.Client, endpoint string, devices Devices, log *slog.Logger) *Sender {
	return &Sender{client: client, endpoint: endpoint, devices: devices, log: log}
}

// Push sends to every device in the background, one round at a time: pushes
// asked for during a round make exactly one more (each only says "sync").
func (s *Sender) Push() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.running {
		s.again = true
		return
	}
	s.running = true
	go func() {
		for {
			ctx, cancel := context.WithTimeout(context.Background(), sendTimeout)
			s.Send(ctx)
			cancel()
			s.mu.Lock()
			if !s.again {
				s.running = false
				s.mu.Unlock()
				return
			}
			s.again = false
			s.mu.Unlock()
		}
	}()
}

// Send sends to every device and forgets the tokens FCM no longer knows.
func (s *Sender) Send(ctx context.Context) {
	tokens, err := s.devices.Devices(ctx)
	if err != nil {
		s.log.Error("push: list devices", "err", err)
		return
	}
	for _, token := range tokens {
		gone, err := s.sendOne(ctx, token)
		if err != nil {
			s.log.Warn("push: send failed", "err", err)
		}
		if gone {
			if err := s.devices.RemoveDevice(ctx, token); err != nil {
				s.log.Error("push: remove device", "err", err)
			} else {
				s.log.Info("push: removed a device FCM no longer knows")
			}
		}
	}
}

type message struct {
	Message struct {
		Token   string            `json:"token"`
		Data    map[string]string `json:"data"`
		Android struct {
			Priority    string `json:"priority"`
			CollapseKey string `json:"collapse_key"`
			TTL         string `json:"ttl"`
		} `json:"android"`
	} `json:"message"`
}

// fcmError is FCM's error body, as much as deciding needs.
type fcmError struct {
	Error struct {
		Code    int    `json:"code"`
		Status  string `json:"status"`
		Message string `json:"message"`
		Details []struct {
			ErrorCode       string `json:"errorCode"`
			FieldViolations []struct {
				Field string `json:"field"`
			} `json:"fieldViolations"`
		} `json:"details"`
	} `json:"error"`
}

// sendOne posts one message; gone says FCM refused the token itself.
func (s *Sender) sendOne(ctx context.Context, token string) (gone bool, err error) {
	var m message
	m.Message.Token = token
	m.Message.Data = map[string]string{"t": "sync"}
	m.Message.Android.Priority = "HIGH"
	m.Message.Android.CollapseKey = "sync"
	m.Message.Android.TTL = "3600s"
	body, err := json.Marshal(m)
	if err != nil {
		return false, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, s.endpoint, bytes.NewReader(body))
	if err != nil {
		return false, err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := s.client.Do(req)
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
	if resp.StatusCode == http.StatusOK {
		return false, nil
	}
	var answer fcmError
	_ = json.Unmarshal(data, &answer)
	codes := ""
	for _, d := range answer.Error.Details {
		if d.ErrorCode != "" {
			codes += d.ErrorCode + " "
		}
		if d.ErrorCode == "UNREGISTERED" {
			gone = true
		}
		// INVALID_ARGUMENT alone may be our message; only a bad token goes.
		for _, v := range d.FieldViolations {
			if v.Field == "message.token" {
				gone = true
			}
		}
	}
	return gone, fmt.Errorf("FCM answered %d %s %s: %s", resp.StatusCode, answer.Error.Status, codes, answer.Error.Message)
}
