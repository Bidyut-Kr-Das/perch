package store

import (
	"context"
	"errors"
	"slices"
	"strings"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"perch/backend/internal/identify"
)

// bookColumns, in the order bookFields scans them. Needs books as b.
const bookColumns = `b.id, b.title, coalesce(b.subtitle, ''), coalesce(b.description, ''), coalesce(b.published, ''), coalesce(b.pages, 0),
	b.genres, coalesce(b.average_rating, 0)::float8, coalesce(b.cover_url, ''), b.isbns, coalesce(b.google_books_id, ''), coalesce(b.open_library_id, ''),
	array(select a.name from book_authors ba join authors a on a.id = ba.author_id where ba.book_id = b.id order by ba.position)`

func bookFields(c *identify.Candidate) []any {
	return []any{&c.BookID, &c.Title, &c.Subtitle, &c.Description, &c.Published, &c.Pages,
		&c.Genres, &c.Rating, &c.CoverURL, &c.ISBNs, &c.GoogleBooksID, &c.OpenLibraryID, &c.Authors}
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

// Book returns ErrNotFound for an id nobody has.
func Book(ctx context.Context, db querier, id int64) (identify.Candidate, error) {
	found, err := findBooks(ctx, db, "b.id = $1", id)
	if err == nil && len(found) == 0 {
		err = ErrNotFound
	}
	if err != nil {
		return identify.Candidate{}, err
	}
	return found[0], nil
}

// Books is the stored books as identify wants them.
type Books struct{ DB *pgxpool.Pool }

func (b Books) FindByISBNs(ctx context.Context, isbns []string) ([]identify.Candidate, error) {
	return FindByISBNs(ctx, b.DB, isbns)
}

func (b Books) FindByTitleAuthor(ctx context.Context, title, author string) ([]identify.Candidate, error) {
	return FindByTitleAuthor(ctx, b.DB, title, author)
}

func (b Books) Save(ctx context.Context, c identify.Candidate) (int64, error) {
	return SaveBook(ctx, b.DB, c)
}

// SaveBook stores a book once for everyone. A book that is already here (same ISBN and a similar title, or same
// title and author) only gains what it was missing. Only book databases may feed this, never a phone.
func SaveBook(ctx context.Context, db *pgxpool.Pool, c identify.Candidate) (int64, error) {
	var id int64
	err := pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
		// One save at a time: two people adding the same new book must not create it twice.
		if _, err := tx.Exec(ctx, "select pg_advisory_xact_lock(hashtext('perch.save_book'))"); err != nil {
			return err
		}
		known, err := FindByISBNs(ctx, tx, c.ISBNs)
		// Book databases sometimes file an ISBN under the wrong book.
		known = slices.DeleteFunc(known, func(k identify.Candidate) bool { return !identify.SameTitle(k.Title, c.Title) })
		if err == nil && len(known) == 0 {
			if len(c.Authors) > 0 {
				known, err = FindByTitleAuthor(ctx, tx, c.Title, c.Authors[0])
			} else {
				known, err = findBooks(ctx, tx, "lower(b.title) = lower($1) and not exists (select 1 from book_authors ba where ba.book_id = b.id)", c.Title)
			}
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
				-- Apple's covers are the only sharp ones, so they replace what another source gave.
				cover_url = case when $8 like 'https://%.mzstatic.com/%' then $8 else coalesce(cover_url, nullif($8, '')) end, isbns = array(select distinct unnest(isbns || $9::text[])),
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
		if len(known) > 0 && len(known[0].Authors) > 0 {
			return nil
		}
		for i, name := range c.Authors {
			if err := addAuthor(ctx, tx, id, strings.TrimSpace(name), i); err != nil {
				return err
			}
		}
		return nil
	})
	return id, err
}

func addAuthor(ctx context.Context, tx pgx.Tx, bookID int64, name string, position int) error {
	if name == "" {
		return nil
	}
	var id int64
	err := tx.QueryRow(ctx, "select id from authors where lower(name) = lower($1)", name).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		err = tx.QueryRow(ctx, "insert into authors (name) values ($1) returning id", name).Scan(&id)
	}
	if err != nil {
		return err
	}
	_, err = tx.Exec(ctx, "insert into book_authors (book_id, author_id, position) values ($1, $2, $3) on conflict do nothing", bookID, id, position)
	return err
}

// nonNil: Postgres stores a nil slice as null, and these columns are never null.
func nonNil(s []string) []string {
	if s == nil {
		return []string{}
	}
	return s
}
