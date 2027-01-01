package store

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// ErrOtherAccount: the Library is already tied to a different Google account. Two accounts are never mixed.
var ErrOtherAccount = errors.New("tied to another Google account")

// LinkGoogle ties userID to the Google account sub. When the account already has a Library, this one's books and
// phones move into it; for a book that is in both, the account's entry stays.
func LinkGoogle(ctx context.Context, db *pgxpool.Pool, userID int64, sub, email string) error {
	return pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
		// The locks also hold back books being added meanwhile, which the delete below would take along.
		rows, err := tx.Query(ctx, "select id, coalesce(google_sub, '') from users where id = $1 or google_sub = $2 order by id for update", userID, sub)
		if err != nil {
			return err
		}
		var id, account int64
		var has, mine string
		found := false
		if _, err = pgx.ForEachRow(rows, []any{&id, &has}, func() error {
			if id == userID {
				found, mine = true, has
			}
			if has == sub {
				account = id
			}
			return nil
		}); err != nil {
			return err
		}
		switch {
		case !found:
			return ErrNotFound
		case mine != "" && mine != sub:
			return ErrOtherAccount
		case account == 0 || account == userID:
			_, err = tx.Exec(ctx, "update users set google_sub = $2, email = $3 where id = $1", userID, sub, email)
			return err
		}
		for _, q := range []string{
			`update user_books b set user_id = $2 where user_id = $1
				and not exists (select 1 from user_books a where a.user_id = $2 and a.book_id = b.book_id)`,
			"update devices set user_id = $2 where user_id = $1",
			"delete from users where id = $1 and id <> $2", // takes the doubles with it
		} {
			if _, err := tx.Exec(ctx, q, userID, account); err != nil {
				return err
			}
		}
		return nil
	})
}
