// Package releases watches Suzu's releases on GitHub, so the phones hear of a
// new one from their server: one address asking instead of each phone, which
// may share its address (and GitHub's hourly limit) with strangers.
package releases

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"strconv"
	"sync/atomic"
	"time"
)

// LatestURL is GitHub's answer for the newest published release.
const LatestURL = "https://api.github.com/repos/EaeDave/suzu/releases/latest"

// every is how often GitHub is asked: 6 of the 60 requests an hour it answers
// an address without a login.
const every = 10 * time.Minute

// maxWait bounds how long a limit header can hold the next check; GitHub's
// limits reset within the hour.
const maxWait = 61 * time.Minute

// Release is what the app reads of a release, under GitHub's own names, so it
// parses this and GitHub's answer alike.
type Release struct {
	Tag     string  `json:"tag_name"`
	HTMLURL string  `json:"html_url"`
	Body    string  `json:"body"`
	Assets  []Asset `json:"assets"`
}

// Asset is a file attached to a release.
type Asset struct {
	Name string `json:"name"`
	URL  string `json:"browser_download_url"`
}

// Watcher keeps the newest release in memory.
type Watcher struct {
	client *http.Client
	url    string
	token  string
	onNew  func()
	log    *slog.Logger
	latest atomic.Pointer[Release]
}

// New returns a Watcher asking url, with a GitHub token when there is one.
// onNew runs when the newest release changes, the first one seen included: one
// published while the server was down must reach the phones too.
func New(url, token string, onNew func(), log *slog.Logger) *Watcher {
	return &Watcher{client: &http.Client{Timeout: 10 * time.Second}, url: url, token: token, onNew: onNew, log: log}
}

// Latest is the newest release, nil until GitHub answered once.
func (w *Watcher) Latest() *Release { return w.latest.Load() }

// Run asks now and then on schedule, until ctx ends.
func (w *Watcher) Run(ctx context.Context) {
	for {
		wait := w.check(ctx)
		select {
		case <-ctx.Done():
			return
		case <-time.After(wait):
		}
	}
}

// check asks once and returns how long to wait before the next time. A failure
// keeps the release already known.
func (w *Watcher) check(ctx context.Context) time.Duration {
	release, wait, err := w.fetch(ctx)
	if err != nil {
		if ctx.Err() == nil {
			w.log.Warn("releases: check failed", "err", err, "next", wait.Round(time.Second).String())
		}
		return wait
	}
	if old := w.latest.Swap(release); old == nil || old.Tag != release.Tag {
		w.log.Info("releases: newest", "tag", release.Tag)
		w.onNew()
	}
	return wait
}

func (w *Watcher) fetch(ctx context.Context) (*Release, time.Duration, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, w.url, nil)
	if err != nil {
		return nil, every, err
	}
	req.Header.Set("Accept", "application/vnd.github+json")
	if w.token != "" {
		req.Header.Set("Authorization", "Bearer "+w.token)
	}
	resp, err := w.client.Do(req)
	if err != nil {
		return nil, every, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, limitWait(resp.Header, time.Now()), fmt.Errorf("GitHub answered %d", resp.StatusCode)
	}
	var release Release
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&release); err != nil {
		return nil, every, fmt.Errorf("GitHub's release could not be read: %w", err)
	}
	if release.Tag == "" {
		return nil, every, fmt.Errorf("GitHub's release has no tag_name")
	}
	return &release, every, nil
}

// limitWait is how long GitHub asks to stay away: Retry-After, or until the
// hourly limit resets once it is used up. Never sooner than the schedule.
func limitWait(h http.Header, now time.Time) time.Duration {
	wait := every
	if seconds, err := strconv.ParseInt(h.Get("Retry-After"), 10, 64); err == nil {
		wait = time.Duration(min(seconds, int64(maxWait/time.Second))) * time.Second
	} else if reset, err := strconv.ParseInt(h.Get("X-RateLimit-Reset"), 10, 64); err == nil && h.Get("X-RateLimit-Remaining") == "0" {
		wait = min(time.Unix(reset, 0).Sub(now), maxWait) + time.Second
	}
	return min(max(wait, every), maxWait)
}
