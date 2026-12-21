package config

import (
	"strings"
	"testing"
)

func env(values map[string]string) func(string) string {
	return func(key string) string { return values[key] }
}

func TestFromEnv(t *testing.T) {
	cfg, err := FromEnv(env(map[string]string{"SUZU_TOKEN": "t"}))
	if err != nil || cfg.Addr != ":3000" || cfg.Token != "t" || cfg.DBPath != "/data/suzu.db" || cfg.PostgresURL != "" {
		t.Fatalf("defaults: got %+v, %v", cfg, err)
	}
	set, err := FromEnv(env(map[string]string{"SUZU_TOKEN": "t", "SUZU_DB": "/tmp/s.db", "DATABASE_URL": "postgres://x"}))
	if err != nil || set.DBPath != "/tmp/s.db" || set.PostgresURL != "postgres://x" {
		t.Fatalf("database settings: got %+v, %v", set, err)
	}
	cases := []struct {
		name     string
		values   map[string]string
		fragment string
	}{
		{"no token", map[string]string{"SUZU_DB": "/tmp/s.db"}, "SUZU_TOKEN"},
		{"bad port", map[string]string{"SUZU_TOKEN": "t", "PORT": "web"}, "PORT"},
		{"port out of range", map[string]string{"SUZU_TOKEN": "t", "PORT": "70000"}, "PORT"},
	}
	for _, c := range cases {
		if _, err := FromEnv(env(c.values)); err == nil || !strings.Contains(err.Error(), c.fragment) {
			t.Errorf("%s: got %v, want an error naming %s", c.name, err, c.fragment)
		}
	}
	if cfg.Firebase != nil {
		t.Fatalf("no FIREBASE_* variables must leave push off, got %+v", cfg.Firebase)
	}
}

func TestFirebaseFromEnv(t *testing.T) {
	full := func() map[string]string {
		return map[string]string{
			"SUZU_TOKEN":               "t",
			"FIREBASE_SERVICE_ACCOUNT": `{"type":"service_account","project_id":"suzu-1","private_key":"secret-key"}`,
			"FIREBASE_APP_ID":          "1:2:android:3", "FIREBASE_API_KEY": "AIza", "FIREBASE_SENDER_ID": "2",
		}
	}
	cfg, err := FromEnv(env(full()))
	if err != nil || cfg.Firebase == nil {
		t.Fatalf("all variables set: got %+v, %v", cfg.Firebase, err)
	}
	if f := cfg.Firebase; f.ProjectID != "suzu-1" || f.AppID != "1:2:android:3" || f.APIKey != "AIza" || f.SenderID != "2" || !strings.Contains(string(f.ServiceAccount), "secret-key") {
		t.Fatalf("got %+v", f)
	}

	partial := full()
	delete(partial, "FIREBASE_API_KEY")
	delete(partial, "FIREBASE_SENDER_ID")
	if _, err := FromEnv(env(partial)); err == nil || !strings.Contains(err.Error(), "FIREBASE_API_KEY, FIREBASE_SENDER_ID") {
		t.Errorf("a partial set: got %v, want an error naming the missing ones", err)
	}
	for _, account := range []string{"not json secret-key", `{"private_key":"secret-key"}`} {
		bad := full()
		bad["FIREBASE_SERVICE_ACCOUNT"] = account
		_, err := FromEnv(env(bad))
		if err == nil || !strings.Contains(err.Error(), "FIREBASE_SERVICE_ACCOUNT") {
			t.Errorf("account %q: got %v, want an error naming FIREBASE_SERVICE_ACCOUNT", account, err)
		}
		if err != nil && strings.Contains(err.Error(), "secret-key") {
			t.Errorf("the error leaks the key: %v", err)
		}
	}
}
