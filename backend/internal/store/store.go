// Package store is everything that touches Postgres.
package store

import (
	"context"
	"embed"
	"errors"
	"fmt"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// Config parses a database URL for use here. The hosted database sits behind a connection pooler, where pgx's
// default of remembering prepared statements on a connection can fail at random.
func Config(url string) (*pgxpool.Config, error) {
	cfg, err := pgxpool.ParseConfig(url)
	if err != nil {
		return nil, errors.New("the database URL does not parse") // the original error can quote the URL, password included
	}
	cfg.ConnConfig.DefaultQueryExecMode = pgx.QueryExecModeExec
	return cfg, nil
}

func Open(ctx context.Context, url string) (*pgxpool.Pool, error) {
	cfg, err := Config(url)
	if err != nil {
		return nil, err
	}
	return pgxpool.NewWithConfig(ctx, cfg)
}

//go:embed migrations/*.sql
var migrations embed.FS

// Migrate applies new migration files in name order, each in its own transaction, and returns their names.
func Migrate(ctx context.Context, db *pgxpool.Pool) ([]string, error) {
	if _, err := db.Exec(ctx, "create table if not exists schema_migrations (name text primary key, applied_at timestamptz not null default now())"); err != nil {
		return nil, err
	}
	files, err := migrations.ReadDir("migrations")
	if err != nil {
		return nil, err
	}
	var applied []string
	for _, f := range files {
		sql, err := migrations.ReadFile("migrations/" + f.Name())
		if err != nil {
			return applied, err
		}
		ran := false
		err = pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
			tag, err := tx.Exec(ctx, "insert into schema_migrations (name) values ($1) on conflict do nothing", f.Name())
			if err != nil || tag.RowsAffected() == 0 {
				return err
			}
			ran = true
			_, err = tx.Exec(ctx, string(sql))
			return err
		})
		if err != nil {
			return applied, fmt.Errorf("%s: %w", f.Name(), err)
		}
		if ran {
			applied = append(applied, f.Name())
		}
	}
	return applied, nil
}
