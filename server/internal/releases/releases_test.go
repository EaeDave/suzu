package releases

import (
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strconv"
	"testing"
	"time"
)

// The phones are woken once per release, the first one seen included; a
// failure keeps the release already known and wakes nobody.
func TestCheckTellsOfEachReleaseOnce(t *testing.T) {
	status, body, auth := 200, `{"tag_name":"v0.1.5","html_url":"h","body":"- a","draft":false,"assets":[{"name":"suzu.apk","browser_download_url":"u","size":1}]}`, ""
	github := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		auth = r.Header.Get("Authorization")
		w.WriteHeader(status)
		_, _ = io.WriteString(w, body)
	}))
	defer github.Close()
	told := 0
	w := New(github.URL, "gh-token", func() { told++ }, slog.New(slog.NewTextHandler(io.Discard, nil)))
	if w.Latest() != nil {
		t.Fatal("a release before GitHub answered")
	}

	step := func(name, wantTag string, wantTold int) {
		t.Helper()
		if wait := w.check(t.Context()); wait != every {
			t.Errorf("%s: next check in %s, want %s", name, wait, every)
		}
		if got := w.Latest(); got == nil || got.Tag != wantTag || told != wantTold {
			t.Fatalf("%s: latest %+v, told %d times; want %s, %d", name, got, told, wantTag, wantTold)
		}
	}
	step("first", "v0.1.5", 1)
	if r := w.Latest(); auth != "Bearer gh-token" || r.Body != "- a" || len(r.Assets) != 1 || r.Assets[0] != (Asset{"suzu.apk", "u"}) {
		t.Fatalf("auth %q, release %+v", auth, r)
	}
	step("same", "v0.1.5", 1)
	body = `{"tag_name":"v0.1.6"}`
	step("newer", "v0.1.6", 2)
	body = `<html>`
	step("not JSON", "v0.1.6", 2)
	body = `{"message":"Not Found"}`
	step("no tag", "v0.1.6", 2)
	status = 500
	step("server error", "v0.1.6", 2)
}

// A used-up limit is waited out, within the hour; anything else keeps the schedule.
func TestLimitWait(t *testing.T) {
	now := time.Unix(1_800_000_000, 0)
	reset := func(d time.Duration) string { return strconv.FormatInt(now.Add(d).Unix(), 10) }
	cases := []struct {
		name    string
		headers map[string]string
		want    time.Duration
	}{
		{"no headers", nil, every},
		{"limit used up", map[string]string{"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": reset(40 * time.Minute)}, 40*time.Minute + time.Second},
		{"limit left", map[string]string{"X-RateLimit-Remaining": "9", "X-RateLimit-Reset": reset(40 * time.Minute)}, every},
		{"resets soon", map[string]string{"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": reset(time.Minute)}, every},
		{"retry after", map[string]string{"Retry-After": "1800"}, 30 * time.Minute},
		{"absurd retry after", map[string]string{"Retry-After": "99999999999"}, maxWait},
		{"absurd reset", map[string]string{"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": "99999999999999"}, maxWait},
	}
	for _, c := range cases {
		h := http.Header{}
		for k, v := range c.headers {
			h.Set(k, v)
		}
		if got := limitWait(h, now); got != c.want {
			t.Errorf("%s: got %s, want %s", c.name, got, c.want)
		}
	}
}
