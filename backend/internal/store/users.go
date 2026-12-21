package store

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
)

// CreateDevice registers a new install as a new user. A secret that is already known returns its user,
// so the phone can safely retry.
func CreateDevice(ctx context.Context, db *pgxpool.Pool, hash []byte) (int64, error) {
	if id, err := UserBySecretHash(ctx, db, hash); err != nil || id != 0 {
		return id, err
	}
	var id int64
	err := pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
		if err := tx.QueryRow(ctx, "insert into users default values returning id").Scan(&id); err != nil {
			return err
		}
		_, err := tx.Exec(ctx, "insert into devices (user_id, secret_sha256) values ($1, $2)", id, hash)
		return err
	})
	var pe *pgconn.PgError
	if errors.As(err, &pe) && pe.Code == "23505" { // the same phone registered twice at once; the other call won
		return UserBySecretHash(ctx, db, hash)
	}
	return id, err
}

// UserBySecretHash returns 0 when no device has this secret.
func UserBySecretHash(ctx context.Context, db *pgxpool.Pool, hash []byte) (int64, error) {
	var id int64
	err := db.QueryRow(ctx, "update devices set last_seen_at = now() where secret_sha256 = $1 returning user_id", hash).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, nil
	}
	return id, err
}
