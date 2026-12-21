// Command suzu-server is the Suzu sync server: the plugin on each computer
// sends what changed and gets what changed elsewhere. Settings come from the
// environment (see internal/config); it stops cleanly on SIGTERM or SIGINT.
package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/EaeDave/suzu/server/internal/config"
	"github.com/EaeDave/suzu/server/internal/httpapi"
	"github.com/EaeDave/suzu/server/internal/push"
	"github.com/EaeDave/suzu/server/internal/releases"
	"github.com/EaeDave/suzu/server/internal/sqlite"
)

// shutdownGrace is how long requests in flight get to finish on stop.
const shutdownGrace = 10 * time.Second

func main() {
	log := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, os.Interrupt)
	defer stop()
	if err := run(ctx, log); err != nil {
		log.Error("suzu-server stopped", "err", err)
		os.Exit(1)
	}
}

func run(ctx context.Context, log *slog.Logger) error {
	cfg, err := config.FromEnv(os.Getenv)
	if err != nil {
		return err
	}
	store, err := sqlite.Open(ctx, cfg.DBPath)
	if err != nil {
		return err
	}
	defer store.Close()
	if err := store.Migrate(ctx); err != nil {
		return err
	}
	if cfg.PostgresURL != "" {
		copied, err := store.ImportPostgres(ctx, cfg.PostgresURL)
		if err != nil {
			return err
		}
		if copied {
			log.Info("copied the data from Postgres (DATABASE_URL); remove that variable now")
		} else {
			log.Info("DATABASE_URL ignored: the SQLite database already has data")
		}
	}
	// Rev 0 on a server that had data means the volume at /data is missing.
	rev, err := store.Rev(ctx)
	if err != nil {
		return err
	}
	log.Info("database", "path", cfg.DBPath, "rev", rev)

	opts := httpapi.Options{Token: cfg.Token, Log: log}
	if f := cfg.Firebase; f != nil {
		client, err := push.Client(f.ServiceAccount)
		if err != nil {
			return err
		}
		opts.Push = push.New(client, push.Endpoint(f.ProjectID), store, log)
		opts.PushClient = &httpapi.PushClient{ProjectID: f.ProjectID, AppID: f.AppID, APIKey: f.APIKey, SenderID: f.SenderID}
		log.Info("push on", "project", f.ProjectID)
	} else {
		log.Info("push off: no FIREBASE_* variables")
	}
	// A new release wakes the phones like a change does: their sync brings it.
	watcher := releases.New(releases.LatestURL, cfg.GitHubToken, func() {
		if opts.Push != nil {
			opts.Push.Push()
		}
	}, log)
	opts.Release = watcher.Latest
	go watcher.Run(ctx)
	handler := httpapi.New(store, opts)

	server := &http.Server{
		Addr:              cfg.Addr,
		Handler:           handler,
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       30 * time.Second,
		// GET /sync/wait moves its own deadline past this.
		WriteTimeout: 30 * time.Second,
		IdleTimeout:  2 * time.Minute,
	}
	server.RegisterOnShutdown(handler.Close)
	served := make(chan error, 1)
	go func() {
		log.Info("suzu-server listening", "addr", cfg.Addr)
		served <- server.ListenAndServe()
	}()

	select {
	case err := <-served:
		if errors.Is(err, http.ErrServerClosed) {
			return nil
		}
		return err
	case <-ctx.Done():
	}
	shutdownCtx, cancel := context.WithTimeout(context.Background(), shutdownGrace)
	defer cancel()
	log.Info("suzu-server stopping")
	return server.Shutdown(shutdownCtx)
}
