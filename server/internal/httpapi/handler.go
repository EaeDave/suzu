// Package httpapi is the server's HTTP side: GET /health for the host's
// health check, POST /sync and GET /sync/wait for the plugin and the app,
// POST and DELETE /devices and GET /config for the app's push. Only a request
// carrying the token gets past /health.
package httpapi

import (
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/EaeDave/suzu/server/internal/releases"
	"github.com/EaeDave/suzu/server/internal/syncing"
)

// MaxBody is the largest request body accepted.
const MaxBody = 5 << 20

// maxDeviceBody bounds POST and DELETE /devices; an FCM token is ~200 bytes.
const maxDeviceBody = 8 << 10

// DefaultWait is how long GET /sync/wait holds before answering 204.
const DefaultWait = 25 * time.Second

// Backend is what the handler needs from storage.
type Backend interface {
	Ping(ctx context.Context) error
	Sync(ctx context.Context, req syncing.Request) (syncing.Response, error)
	Rev(ctx context.Context) (int64, error)
	AddDevice(ctx context.Context, token string) error
	RemoveDevice(ctx context.Context, token string) error
}

// Pusher wakes the phones in the background after a sync wrote rows.
type Pusher interface{ Push() }

// PushClient is the Firebase client setup GET /config hands to the app.
type PushClient struct {
	ProjectID string `json:"projectId"`
	AppID     string `json:"appId"`
	APIKey    string `json:"apiKey"`
	SenderID  string `json:"senderId"`
}

// Options set up the handler.
type Options struct {
	// Token is the secret clients send as "Authorization: Bearer <token>".
	Token string
	Log   *slog.Logger
	// Push and PushClient are nil when Firebase is off.
	Push       Pusher
	PushClient *PushClient
	// Release is the newest release of the app (nil when not known yet); nil when not watched.
	Release func() *releases.Release
	// Wait is how long GET /sync/wait holds; 0 means DefaultWait.
	Wait time.Duration
}

// Handler is the server's HTTP handler.
type Handler struct {
	http.Handler
	backend     Backend
	tokenDigest [sha256.Size]byte
	log         *slog.Logger
	push        Pusher
	pushClient  *PushClient
	release     func() *releases.Release
	wait        time.Duration
	waiters     waiters
}

// New returns the server's handler.
func New(backend Backend, opts Options) *Handler {
	h := &Handler{
		backend: backend, tokenDigest: sha256.Sum256([]byte(opts.Token)), log: opts.Log,
		push: opts.Push, pushClient: opts.PushClient, release: opts.Release, wait: opts.Wait,
		waiters: waiters{ch: make(chan struct{})},
	}
	if h.wait <= 0 {
		h.wait = DefaultWait
	}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", h.health)
	// Any method: the token is checked before the method, so a stranger
	// learns nothing about the routes.
	mux.HandleFunc("/sync", h.authorize(h.sync))
	mux.HandleFunc("/sync/wait", h.authorize(h.syncWait))
	mux.HandleFunc("/devices", h.authorize(h.devices))
	mux.HandleFunc("/config", h.authorize(h.config))
	mux.HandleFunc("/", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusNotFound, errorBody{"not found"})
	})
	h.Handler = mux
	return h
}

// Close ends every wait (204) and answers new ones at once, so a shutdown
// does not hold for them.
func (h *Handler) Close() { h.waiters.close() }

// waiters is a broadcast: wake closes the channel every wait holds.
type waiters struct {
	mu     sync.Mutex
	ch     chan struct{}
	closed bool
}

func (w *waiters) channel() (<-chan struct{}, bool) {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.ch, w.closed
}

func (w *waiters) wake() {
	w.mu.Lock()
	defer w.mu.Unlock()
	if !w.closed {
		close(w.ch)
		w.ch = make(chan struct{})
	}
}

func (w *waiters) close() {
	w.mu.Lock()
	defer w.mu.Unlock()
	if !w.closed {
		w.closed = true
		close(w.ch)
	}
}

type errorBody struct {
	Error string `json:"error"`
}

func (h *Handler) health(w http.ResponseWriter, r *http.Request) {
	if err := h.backend.Ping(r.Context()); err != nil {
		h.log.Error("health: database unreachable", "err", err)
		writeJSON(w, http.StatusServiceUnavailable, errorBody{"database unreachable"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

// authorize answers 401 with no body unless the request carries the token.
func (h *Handler) authorize(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !h.authorized(r.Header.Get("Authorization")) {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		next(w, r)
	}
}

// onlyMethods answers 405 unless the request uses one of methods.
func onlyMethods(w http.ResponseWriter, r *http.Request, methods ...string) bool {
	for _, m := range methods {
		if r.Method == m {
			return true
		}
	}
	w.Header().Set("Allow", strings.Join(methods, ", "))
	writeJSON(w, http.StatusMethodNotAllowed, errorBody{"use " + strings.Join(methods, " or ")})
	return false
}

func (h *Handler) sync(w http.ResponseWriter, r *http.Request) {
	if !onlyMethods(w, r, http.MethodPost) {
		return
	}
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, MaxBody))
	if err != nil {
		var tooBig *http.MaxBytesError
		if errors.As(err, &tooBig) {
			writeJSON(w, http.StatusBadRequest, errorBody{fmt.Sprintf("body is over %d bytes, expected smaller batches", MaxBody)})
			return
		}
		writeJSON(w, http.StatusBadRequest, errorBody{"body could not be read"})
		return
	}
	req, err := syncing.ParseRequest(body)
	if syncing.IsInvalid(err) {
		writeJSON(w, http.StatusBadRequest, errorBody{err.Error()})
		return
	}
	if err != nil {
		h.log.Error("sync request unreadable", "err", err)
		writeJSON(w, http.StatusInternalServerError, errorBody{"internal error"})
		return
	}
	resp, err := h.backend.Sync(r.Context(), req)
	if err != nil {
		h.log.Error("sync failed", "err", err, "rows", len(req.Rows))
		writeJSON(w, http.StatusInternalServerError, errorBody{"internal error"})
		return
	}
	if resp.Wrote {
		h.waiters.wake()
		if h.push != nil {
			h.push.Push()
		}
	}
	writeJSON(w, http.StatusOK, struct {
		syncing.Response
		Release *releases.Release `json:"release,omitempty"`
	}{resp, h.releaseFor(r.URL.Query().Get("app"))})
}

// releaseFor is the newest release when it is not the version the app says it
// runs (POST /sync?app=0.1.5). The plugin says none and gets none.
func (h *Handler) releaseFor(app string) *releases.Release {
	if app == "" || h.release == nil {
		return nil
	}
	latest := h.release()
	if latest == nil || strings.TrimPrefix(latest.Tag, "v") == app {
		return nil
	}
	return latest
}

// syncWait answers {"rev": R} once the server's rev differs from ?rev (a rev
// past the server's means a recreated database: the client must sync too), or
// 204 after the wait.
func (h *Handler) syncWait(w http.ResponseWriter, r *http.Request) {
	if !onlyMethods(w, r, http.MethodGet) {
		return
	}
	since, err := strconv.ParseInt(r.URL.Query().Get("rev"), 10, 64)
	if err != nil || since < 0 {
		writeJSON(w, http.StatusBadRequest, errorBody{"rev must be a whole number from 0, the rev of the last sync"})
		return
	}
	// The server's WriteTimeout must not cut the wait.
	_ = http.NewResponseController(w).SetWriteDeadline(time.Now().Add(h.wait + 10*time.Second))
	timer := time.NewTimer(h.wait)
	defer timer.Stop()
	for {
		// The channel before the rev: a sync landing in between still wakes.
		woken, closed := h.waiters.channel()
		rev, err := h.backend.Rev(r.Context())
		if err != nil {
			if r.Context().Err() == nil {
				h.log.Error("sync wait failed", "err", err)
				writeJSON(w, http.StatusInternalServerError, errorBody{"internal error"})
			}
			return
		}
		if rev != since {
			writeJSON(w, http.StatusOK, map[string]int64{"rev": rev})
			return
		}
		if closed {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		select {
		case <-woken:
		case <-timer.C:
			w.WriteHeader(http.StatusNoContent)
			return
		case <-r.Context().Done():
			return
		}
	}
}

// devices keeps (POST) or forgets (DELETE) a phone's push token.
func (h *Handler) devices(w http.ResponseWriter, r *http.Request) {
	if !onlyMethods(w, r, http.MethodPost, http.MethodDelete) {
		return
	}
	var body struct {
		Token string `json:"token"`
	}
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxDeviceBody))
	if err != nil || json.Unmarshal(data, &body) != nil {
		writeJSON(w, http.StatusBadRequest, errorBody{`body must be {"token":"<FCM registration token>"}`})
		return
	}
	if body.Token == "" || len(body.Token) > 4096 {
		writeJSON(w, http.StatusBadRequest, errorBody{"token must be an FCM registration token, 1 to 4096 characters"})
		return
	}
	if r.Method == http.MethodPost {
		err = h.backend.AddDevice(r.Context(), body.Token)
	} else {
		err = h.backend.RemoveDevice(r.Context(), body.Token)
	}
	if err != nil {
		h.log.Error("devices failed", "err", err, "method", r.Method)
		writeJSON(w, http.StatusInternalServerError, errorBody{"internal error"})
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// config hands the app the Firebase client setup, or push null when off.
func (h *Handler) config(w http.ResponseWriter, r *http.Request) {
	if !onlyMethods(w, r, http.MethodGet) {
		return
	}
	writeJSON(w, http.StatusOK, struct {
		Push *PushClient `json:"push"`
	}{h.pushClient})
}

// authorized compares digests, so neither the token's content nor its length
// leaks through timing.
func (h *Handler) authorized(header string) bool {
	token, ok := strings.CutPrefix(header, "Bearer ")
	if !ok || token == "" {
		return false
	}
	digest := sha256.Sum256([]byte(token))
	return subtle.ConstantTimeCompare(digest[:], h.tokenDigest[:]) == 1
}

func writeJSON(w http.ResponseWriter, status int, body any) {
	data, err := json.Marshal(body)
	if err != nil {
		http.Error(w, `{"error":"internal error"}`, http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_, _ = w.Write(data)
}
