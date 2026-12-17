// Package config reads the server's settings from the environment.
package config

import (
	"fmt"
	"strconv"
)

// Config is what the server needs to start.
type Config struct {
	// DatabaseURL is the Postgres connection URL.
	DatabaseURL string
	// Token is the secret the plugin sends as a bearer token.
	Token string
	// Addr is where to listen, like ":3000".
	Addr string
}

// FromEnv reads DATABASE_URL, SUZU_TOKEN and PORT (default 3000) through
// getenv, failing on the first missing or bad value.
func FromEnv(getenv func(string) string) (Config, error) {
	cfg := Config{DatabaseURL: getenv("DATABASE_URL"), Token: getenv("SUZU_TOKEN")}
	if cfg.DatabaseURL == "" {
		return Config{}, fmt.Errorf("DATABASE_URL is empty, expected the Postgres URL")
	}
	if cfg.Token == "" {
		return Config{}, fmt.Errorf("SUZU_TOKEN is empty, expected the token the plugin sends")
	}
	port := getenv("PORT")
	if port == "" {
		port = "3000"
	}
	if n, err := strconv.Atoi(port); err != nil || n < 1 || n > 65535 {
		return Config{}, fmt.Errorf("PORT is %q, expected a port number from 1 to 65535", port)
	}
	cfg.Addr = ":" + port
	return cfg, nil
}
