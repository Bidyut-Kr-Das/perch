package store

import (
	"context"
	"errors"
	"slices"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"

	"perch/backend/internal/identify"
)

var ErrNotFound = errors.New("not found")

var Statuses = []string{"want", "reading", "read", "on_hold", "dropped"}

func ValidStatus(s string) bool { return slices.Contains(Statuses, s) }

// Shelf is one person's copy of a book. Dates are YYYY-MM-DD.
type Shelf struct {
	ID           int64              `json:"id"`
	BookID       int64              `json:"bookId"`
	Status       string             `json:"status"`
	CurrentPage  *int               `json:"currentPage"`
	Rating       *int               `json:"rating"`
	StartedOn    *string            `json:"startedOn"`
	FinishedOn   *string            `json:"finishedOn"`
	Series       *string            `json:"series"`
	SeriesNumber *string            `json:"seriesNumber"`
	Cover        *string            `json:"cover"` // the reader's own choice, instead of the book's
	Owned        bool               `json:"owned"` // or else on the wishlist
	Book         identify.Candidate `json:"book"`
}

// Patch changes only what is set. Rating 0 and an empty text or date clear the value.
type Patch struct {
	Status               *string
	CurrentPage          *int
	Rating               *int
	StartedOn            *string
	FinishedOn           *string
	Series, SeriesNumber *string
	Cover                *string
	Owned                *bool
}

// ApplyStatus fills in the dates nobody should have to type.
func ApplyStatus(s Shelf, status, today string) Shelf {
	if status == "reading" && s.StartedOn == nil {
		s.StartedOn = &today
	}
	if status != "read" {
		s.FinishedOn = nil // moved to Read by mistake, or reading it again
	} else if s.Status != "read" && s.FinishedOn == nil {
		s.FinishedOn = &today
	}
	s.Status = status
	return s
}

// shelves reads user_books as u with their books. Every caller limits it to one user.
func shelves(ctx context.Context, db querier, userID int64, and string, args ...any) ([]Shelf, error) {
	rows, err := db.Query(ctx, `select u.id, u.book_id, u.status, u.current_page, u.rating, u.started_on::text, u.finished_on::text, u.series, u.series_number, u.cover_key, u.owned, `+bookColumns+`
		from user_books u join books b on b.id = u.book_id where u.user_id = $1 `+and, append([]any{userID}, args...)...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(row pgx.CollectableRow) (s Shelf, err error) {
		return s, row.Scan(append([]any{&s.ID, &s.BookID, &s.Status, &s.CurrentPage, &s.Rating, &s.StartedOn, &s.FinishedOn, &s.Series, &s.SeriesNumber, &s.Cover, &s.Owned}, bookFields(&s.Book)...)...)
	})
}

func one(s []Shelf, err error) (Shelf, error) {
	if err != nil {
		return Shelf{}, err
	}
	if len(s) == 0 {
		return Shelf{}, ErrNotFound
	}
	return s[0], nil
}

// ListShelf is newest first.
func ListShelf(ctx context.Context, db *pgxpool.Pool, userID int64) ([]Shelf, error) {
	return shelves(ctx, db, userID, "order by u.id desc")
}

// AddToShelf leaves a book that is already there as it is; created says which happened.
// A book added as already read gets no finish date: it was finished on some earlier day.
func AddToShelf(ctx context.Context, db *pgxpool.Pool, userID, bookID int64, status, series, seriesNumber, today string) (s Shelf, created bool, err error) {
	var started *string
	if status == "reading" {
		started = &today
	}
	tag, err := db.Exec(ctx, "insert into user_books (user_id, book_id, status, started_on, series, series_number) values ($1, $2, $3, $4::text::date, nullif($5, ''), nullif($6, '')) on conflict (user_id, book_id) do nothing",
		userID, bookID, status, started, series, seriesNumber)
	var pe *pgconn.PgError
	if errors.As(err, &pe) && pe.Code == "23503" { // foreign key: no such book
		return s, false, ErrNotFound
	}
	if err != nil {
		return s, false, err
	}
	s, err = one(shelves(ctx, db, userID, "and u.book_id = $2", bookID))
	return s, tag.RowsAffected() == 1, err
}

// UpdateShelf returns ErrNotFound for an entry that does not exist or is someone else's.
func UpdateShelf(ctx context.Context, db *pgxpool.Pool, userID, id int64, p Patch, today string) (Shelf, error) {
	var s Shelf
	err := pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
		var err error
		if s, err = one(shelves(ctx, tx, userID, "and u.id = $2 for update of u", id)); err != nil {
			return err
		}
		if p.Status != nil {
			s = ApplyStatus(s, *p.Status, today)
		}
		if p.CurrentPage != nil {
			s.CurrentPage = p.CurrentPage
		}
		if p.Rating != nil {
			if s.Rating = p.Rating; *p.Rating == 0 {
				s.Rating = nil
			}
		}
		if p.Owned != nil {
			s.Owned = *p.Owned
		}
		for _, f := range []struct{ to, from **string }{
			{&s.StartedOn, &p.StartedOn}, {&s.FinishedOn, &p.FinishedOn}, {&s.Series, &p.Series}, {&s.SeriesNumber, &p.SeriesNumber}, {&s.Cover, &p.Cover},
		} {
			if *f.from != nil {
				if *f.to = *f.from; **f.from == "" {
					*f.to = nil
				}
			}
		}
		_, err = tx.Exec(ctx, `update user_books set status = $3, current_page = $4, rating = $5, started_on = $6::text::date, finished_on = $7::text::date,
			series = $8, series_number = $9, cover_key = $10, owned = $11, updated_at = now() where user_id = $1 and id = $2`, userID, id, s.Status, s.CurrentPage, s.Rating, s.StartedOn, s.FinishedOn, s.Series, s.SeriesNumber, s.Cover, s.Owned)
		return err
	})
	return s, err
}

func DeleteShelf(ctx context.Context, db *pgxpool.Pool, userID, id int64) error {
	tag, err := db.Exec(ctx, "delete from user_books where user_id = $1 and id = $2", userID, id)
	if err == nil && tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return err
}
