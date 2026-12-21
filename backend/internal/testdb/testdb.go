// Package testdb gives each test its own throwaway Postgres schema, never the public one.
package testdb

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"testing"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"perch/backend/internal/config"
	"perch/backend/internal/store"
)

func Pool(t *testing.T) *pgxpool.Pool {
	t.Helper()
	t.Parallel() // every test has its own schema, and most of the time is network
	url := config.Load().DatabaseURL
	if url == "" {
		t.Skip("DATABASE_URL is not set")
	}
	ctx := context.Background()
	b := make([]byte, 4)
	rand.Read(b)
	schema := "test_" + hex.EncodeToString(b)

	cfg, err := pgxpool.ParseConfig(url)
	if err != nil {
		t.Fatal("DATABASE_URL does not parse") // not the error itself: it can quote the URL
	}
	cfg.MaxConns = 4
	// A connect-time search_path is silently ignored by some hosts, so set it on every connection and check it.
	// Without this check the tests would write to the real tables.
	cfg.AfterConnect = func(ctx context.Context, c *pgx.Conn) error {
		if _, err := c.Exec(ctx, "create schema if not exists "+schema); err != nil {
			return err
		}
		if _, err := c.Exec(ctx, "set search_path to "+schema); err != nil {
			return err
		}
		var got string
		if err := c.QueryRow(ctx, "select array_to_string(current_schemas(false), ',')").Scan(&got); err != nil {
			return err
		}
		if got != schema {
			return fmt.Errorf("not isolated: connection uses schema %q, want %q", got, schema)
		}
		return nil
	}
	db, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if _, err := db.Exec(ctx, "drop schema "+schema+" cascade"); err != nil {
			t.Errorf("could not drop %s: %v", schema, err)
		}
		db.Close()
	})
	if _, err := store.Migrate(ctx, db); err != nil {
		t.Fatal(err)
	}
	return db
}
