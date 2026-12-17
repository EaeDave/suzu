// Package httpapi is the server's HTTP side: GET /health for the host's
// health check and POST /sync for the plugin. Only a request carrying the
// token gets past /health.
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
	"strings"

	"github.com/EaeDave/suzu/server/internal/syncing"
)

// MaxBody is the largest request body accepted.
const MaxBody = 5 << 20

// Backend is what the handler needs from storage.
type Backend interface {
	Ping(ctx context.Context) error
	Sync(ctx context.Context, req syncing.Request) (syncing.Response, error)
}

// New returns the server's handler. token is the secret the plugin sends as
// "Authorization: Bearer <token>".
func New(backend Backend, token string, log *slog.Logger) http.Handler {
	h := &handler{backend: backend, tokenDigest: sha256.Sum256([]byte(token)), log: log}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", h.health)
	// Any method: the token is checked before the method, so a stranger
	// learns nothing about /sync.
	mux.HandleFunc("/sync", h.sync)
	mux.HandleFunc("/", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusNotFound, errorBody{"not found"})
	})
	return mux
}

type handler struct {
	backend     Backend
	tokenDigest [sha256.Size]byte
	log         *slog.Logger
}

type errorBody struct {
	Error string `json:"error"`
}

func (h *handler) health(w http.ResponseWriter, r *http.Request) {
	if err := h.backend.Ping(r.Context()); err != nil {
		h.log.Error("health: database unreachable", "err", err)
		writeJSON(w, http.StatusServiceUnavailable, errorBody{"database unreachable"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (h *handler) sync(w http.ResponseWriter, r *http.Request) {
	if !h.authorized(r.Header.Get("Authorization")) {
		w.WriteHeader(http.StatusUnauthorized)
		return
	}
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", http.MethodPost)
		writeJSON(w, http.StatusMethodNotAllowed, errorBody{"use POST"})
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
	writeJSON(w, http.StatusOK, resp)
}

// authorized compares digests, so neither the token's content nor its length
// leaks through timing.
func (h *handler) authorized(header string) bool {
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
