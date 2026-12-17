package config

import (
	"strings"
	"testing"
)

func env(values map[string]string) func(string) string {
	return func(key string) string { return values[key] }
}

func TestFromEnv(t *testing.T) {
	cfg, err := FromEnv(env(map[string]string{"DATABASE_URL": "postgres://x", "SUZU_TOKEN": "t"}))
	if err != nil || cfg.Addr != ":3000" || cfg.Token != "t" || cfg.DatabaseURL != "postgres://x" {
		t.Fatalf("defaults: got %+v, %v", cfg, err)
	}
	cases := []struct {
		name     string
		values   map[string]string
		fragment string
	}{
		{"no database", map[string]string{"SUZU_TOKEN": "t"}, "DATABASE_URL"},
		{"no token", map[string]string{"DATABASE_URL": "postgres://x"}, "SUZU_TOKEN"},
		{"bad port", map[string]string{"DATABASE_URL": "postgres://x", "SUZU_TOKEN": "t", "PORT": "web"}, "PORT"},
		{"port out of range", map[string]string{"DATABASE_URL": "postgres://x", "SUZU_TOKEN": "t", "PORT": "70000"}, "PORT"},
	}
	for _, c := range cases {
		if _, err := FromEnv(env(c.values)); err == nil || !strings.Contains(err.Error(), c.fragment) {
			t.Errorf("%s: got %v, want an error naming %s", c.name, err, c.fragment)
		}
	}
}
