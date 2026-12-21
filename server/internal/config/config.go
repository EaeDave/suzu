// Package config reads the server's settings from the environment.
package config

import (
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
)

// Config is what the server needs to start.
type Config struct {
	// DBPath is the SQLite database file.
	DBPath string
	// PostgresURL is an older server's Postgres, copied once into an empty
	// DBPath; empty when there is none.
	PostgresURL string
	// Token is the secret the plugin sends as a bearer token.
	Token string
	// Addr is where to listen, like ":3000".
	Addr string
	// GitHubToken raises GitHub's hourly limit for the release check; usually empty.
	GitHubToken string
	// Firebase turns on push to phones; nil when its variables are absent.
	Firebase *Firebase
}

// Firebase is what push needs: the service account the server sends with and
// the client settings GET /config hands to the app.
type Firebase struct {
	// ServiceAccount is the service account's JSON key (a secret).
	ServiceAccount []byte
	// ProjectID comes from the service account.
	ProjectID string
	AppID     string
	APIKey    string
	SenderID  string
}

// firebaseVars are all set or all absent.
var firebaseVars = []string{"FIREBASE_SERVICE_ACCOUNT", "FIREBASE_APP_ID", "FIREBASE_API_KEY", "FIREBASE_SENDER_ID"}

// FromEnv reads SUZU_TOKEN, SUZU_DB (default /data/suzu.db), PORT (default
// 3000), the optional DATABASE_URL, GITHUB_TOKEN and FIREBASE_* variables through getenv,
// failing on the first missing or bad value.
func FromEnv(getenv func(string) string) (Config, error) {
	cfg := Config{DBPath: getenv("SUZU_DB"), PostgresURL: getenv("DATABASE_URL"), Token: getenv("SUZU_TOKEN"), GitHubToken: getenv("GITHUB_TOKEN")}
	if cfg.DBPath == "" {
		cfg.DBPath = "/data/suzu.db"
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
	firebase, err := firebaseFromEnv(getenv)
	if err != nil {
		return Config{}, err
	}
	cfg.Firebase = firebase
	return cfg, nil
}

func firebaseFromEnv(getenv func(string) string) (*Firebase, error) {
	var missing []string
	for _, name := range firebaseVars {
		if getenv(name) == "" {
			missing = append(missing, name)
		}
	}
	if len(missing) == len(firebaseVars) {
		return nil, nil
	}
	if len(missing) > 0 {
		return nil, fmt.Errorf("%s empty while other FIREBASE_* variables are set, expected all of them or none", strings.Join(missing, ", "))
	}
	key := []byte(getenv("FIREBASE_SERVICE_ACCOUNT"))
	var account struct {
		ProjectID string `json:"project_id"`
	}
	// The error never quotes the key: it is a secret.
	if json.Unmarshal(key, &account) != nil || account.ProjectID == "" {
		return nil, fmt.Errorf("FIREBASE_SERVICE_ACCOUNT is not a service account JSON key with a project_id")
	}
	return &Firebase{
		ServiceAccount: key, ProjectID: account.ProjectID,
		AppID: getenv("FIREBASE_APP_ID"), APIKey: getenv("FIREBASE_API_KEY"), SenderID: getenv("FIREBASE_SENDER_ID"),
	}, nil
}
