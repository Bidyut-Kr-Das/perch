package store

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"perch/backend/internal/identify"
)

// bookColumns, in the order bookFields scans them. Needs books as b.
const bookColumns = `b.id, b.title, coalesce(b.subtitle, ''), coalesce(b.description, ''), coalesce(b.published, ''), coalesce(b.pages, 0),
	b.genres, coalesce(b.average_rating, 0)::float8, coalesce(b.cover_url, ''), b.isbns, coalesce(b.google_books_id, ''), coalesce(b.open_library_id, ''),
	array(select a.name from book_authors ba join authors a on a.id = ba.author_id where ba.book_id = b.id order by ba.position),
	coalesce((select s.name from book_series bs join series s on s.id = bs.series_id where bs.book_id = b.id order by s.id limit 1), ''),
	coalesce((select bs.number from book_series bs where bs.book_id = b.id order by bs.series_id limit 1), '')`

func bookFields(c *identify.Candidate) []any {
	return []any{&c.BookID, &c.Title, &c.Subtitle, &c.Description, &c.Published, &c.Pages,
		&c.Genres, &c.Rating, &c.CoverURL, &c.ISBNs, &c.GoogleBooksID, &c.OpenLibraryID, &c.Authors, &c.Series, &c.SeriesNumber}
}

type querier interface {
	Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error)
}

func findBooks(ctx context.Context, db querier, where string, args ...any) ([]identify.Candidate, error) {
	rows, err := db.Query(ctx, "select "+bookColumns+" from books b where "+where+" order by b.id limit 5", args...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(row pgx.CollectableRow) (c identify.Candidate, err error) {
		return c, row.Scan(bookFields(&c)...)
	})
}

// FindByISBNs matches any edition. The numbers must be ISBN-13 (identify.NormalizeISBN).
func FindByISBNs(ctx context.Context, db querier, isbns []string) ([]identify.Candidate, error) {
	return findBooks(ctx, db, "b.isbns && $1", isbns)
}

// FindByTitleAuthor ignores case. An empty author matches any.
func FindByTitleAuthor(ctx context.Context, db querier, title, author string) ([]identify.Candidate, error) {
	return findBooks(ctx, db, `lower(replace(b.title, '’', '''')) = lower(replace($1, '’', '''')) and ($2 = '' or exists (
		select 1 from book_authors ba join authors a on a.id = ba.author_id where ba.book_id = b.id and lower(a.name) = lower($2)))`, title, author)
}

// Books is the stored books as identify wants them.
type Books struct{ DB *pgxpool.Pool }

func (b Books) FindByISBNs(ctx context.Context, isbns []string) ([]identify.Candidate, error) {
	return FindByISBNs(ctx, b.DB, isbns)
}

func (b Books) FindByTitleAuthor(ctx context.Context, title, author string) ([]identify.Candidate, error) {
	return FindByTitleAuthor(ctx, b.DB, title, author)
}

// SaveBook stores a book once for everyone. A book that is already here (same ISBN, or same title and author)
// only gains what it was missing.
func SaveBook(ctx context.Context, db *pgxpool.Pool, c identify.Candidate) (int64, error) {
	var id int64
	err := pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
		// One save at a time: two people adding the same new book must not create it twice.
		if _, err := tx.Exec(ctx, "select pg_advisory_xact_lock(hashtext('perch.save_book'))"); err != nil {
			return err
		}
		known, err := FindByISBNs(ctx, tx, c.ISBNs)
		if err == nil && len(known) == 0 && len(c.Authors) > 0 {
			known, err = FindByTitleAuthor(ctx, tx, c.Title, c.Authors[0])
		}
		if err != nil {
			return err
		}
		if len(known) > 0 {
			id = known[0].BookID
			_, err := tx.Exec(ctx, `update books set
				subtitle = coalesce(subtitle, nullif($2, '')), description = coalesce(description, nullif($3, '')),
				published = coalesce(published, nullif($4, '')), pages = coalesce(pages, nullif($5, 0)),
				genres = case when genres = '{}' then $6 else genres end, average_rating = coalesce(average_rating, nullif($7::float8, 0)),
				cover_url = coalesce(cover_url, nullif($8, '')), isbns = array(select distinct unnest(isbns || $9::text[])),
				google_books_id = coalesce(google_books_id, nullif($10, '')), open_library_id = coalesce(open_library_id, nullif($11, '')),
				updated_at = now() where id = $1`,
				id, c.Subtitle, c.Description, c.Published, c.Pages, nonNil(c.Genres), c.Rating, c.CoverURL, nonNil(c.ISBNs), c.GoogleBooksID, c.OpenLibraryID)
			if err != nil {
				return err
			}
		} else {
			err := tx.QueryRow(ctx, `insert into books
				(title, subtitle, description, published, pages, genres, average_rating, cover_url, isbns, google_books_id, open_library_id)
				values ($1, nullif($2, ''), nullif($3, ''), nullif($4, ''), nullif($5, 0), $6, nullif($7::float8, 0), nullif($8, ''), $9, nullif($10, ''), nullif($11, ''))
				returning id`,
				c.Title, c.Subtitle, c.Description, c.Published, c.Pages, nonNil(c.Genres), c.Rating, c.CoverURL, nonNil(c.ISBNs), c.GoogleBooksID, c.OpenLibraryID).Scan(&id)
			if err != nil {
				return err
			}
		}
		if len(known) == 0 || len(known[0].Authors) == 0 {
			for i, name := range c.Authors {
				if err := link(ctx, tx, "authors", name, "insert into book_authors (book_id, author_id, position) values ($1, $2, $3) on conflict do nothing", id, i); err != nil {
					return err
				}
			}
		}
		if c.Series != "" && (len(known) == 0 || known[0].Series == "") {
			return link(ctx, tx, "series", c.Series, "insert into book_series (book_id, series_id, number) values ($1, $2, nullif($3, '')) on conflict do nothing", id, c.SeriesNumber)
		}
		return nil
	})
	return id, err
}

// link finds or creates a named row in table (authors or series), then ties it to the book.
func link(ctx context.Context, tx pgx.Tx, table, name, insert string, bookID int64, extra any) error {
	var id int64
	err := tx.QueryRow(ctx, "select id from "+table+" where lower(name) = lower($1)", name).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		err = tx.QueryRow(ctx, "insert into "+table+" (name) values ($1) returning id", name).Scan(&id)
	}
	if err != nil {
		return err
	}
	_, err = tx.Exec(ctx, insert, bookID, id, extra)
	return err
}

// nonNil: Postgres stores a nil slice as null, and these columns are never null.
func nonNil(s []string) []string {
	if s == nil {
		return []string{}
	}
	return s
}
