package api

import (
	"errors"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"

	"perch/backend/internal/auth"
	"perch/backend/internal/identify"
	"perch/backend/internal/store"
)

func today() string { return time.Now().UTC().Format(time.DateOnly) }

func (d Deps) listLibrary(w http.ResponseWriter, r *http.Request) {
	list, err := store.ListShelf(r.Context(), d.DB, auth.UserID(r.Context()))
	if err != nil {
		fail(w, r, err)
		return
	}
	writeJSON(w, http.StatusOK, list)
}

func (d Deps) addToLibrary(w http.ResponseWriter, r *http.Request) {
	var in struct {
		BookID    int64
		Candidate *identify.Candidate
		Status    string
	}
	if !readJSON(w, r, &in) {
		return
	}
	if in.Status == "" {
		in.Status = "want"
	}
	if !store.ValidStatus(in.Status) {
		writeErr(w, http.StatusBadRequest, "unknown status")
		return
	}
	if in.BookID == 0 {
		if in.Candidate == nil {
			writeErr(w, http.StatusBadRequest, "bookId or candidate is needed")
			return
		}
		if msg := checkCandidate(in.Candidate); msg != "" {
			writeErr(w, http.StatusBadRequest, msg)
			return
		}
		id, err := store.SaveBook(r.Context(), d.DB, *in.Candidate)
		if err != nil {
			fail(w, r, err)
			return
		}
		in.BookID = id
	}
	s, created, err := store.AddToShelf(r.Context(), d.DB, auth.UserID(r.Context()), in.BookID, in.Status, today())
	if failed(w, r, err) {
		return
	}
	if created {
		writeJSON(w, http.StatusCreated, s)
	} else {
		writeJSON(w, http.StatusOK, s)
	}
}

func (d Deps) updateLibrary(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64) // an odd id becomes 0, which nobody has
	var p store.Patch
	if !readJSON(w, r, &p) {
		return
	}
	switch {
	case p.Status != nil && !store.ValidStatus(*p.Status):
		writeErr(w, http.StatusBadRequest, "unknown status")
	case p.Rating != nil && (*p.Rating < 0 || *p.Rating > 5):
		writeErr(w, http.StatusBadRequest, "rating is 1 to 5, or 0 for none")
	case p.CurrentPage != nil && (*p.CurrentPage < 0 || *p.CurrentPage > 100_000):
		writeErr(w, http.StatusBadRequest, "page is out of range")
	case !validDate(p.StartedOn) || !validDate(p.FinishedOn):
		writeErr(w, http.StatusBadRequest, "dates are YYYY-MM-DD")
	default:
		s, err := store.UpdateShelf(r.Context(), d.DB, auth.UserID(r.Context()), id, p, today())
		if !failed(w, r, err) {
			writeJSON(w, http.StatusOK, s)
		}
	}
}

func (d Deps) deleteFromLibrary(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if !failed(w, r, store.DeleteShelf(r.Context(), d.DB, auth.UserID(r.Context()), id)) {
		w.WriteHeader(http.StatusNoContent)
	}
}

// failed answers for err, if there is one: 404 for a missing entry, 500 for the rest.
func failed(w http.ResponseWriter, r *http.Request, err error) bool {
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "not found")
	} else if err != nil {
		fail(w, r, err)
	}
	return err != nil
}

func validDate(s *string) bool {
	if s == nil || *s == "" {
		return true
	}
	_, err := time.Parse(time.DateOnly, *s)
	return err == nil
}

// Covers are shown to everyone who has the book, so they may only come from the book databases.
var coverHosts = []string{"covers.openlibrary.org", "books.google.com"}

// checkCandidate tidies a book sent by a phone before it enters the table everyone shares. It returns what is wrong, or "".
func checkCandidate(c *identify.Candidate) string {
	c.Title = strings.TrimSpace(c.Title)
	c.Authors = slices.DeleteFunc(c.Authors, func(s string) bool { return strings.TrimSpace(s) == "" })
	if c.Title == "" {
		return "a title is needed"
	}
	for _, s := range slices.Concat([]string{c.Title, c.Subtitle, c.Published, c.CoverURL, c.Series, c.SeriesNumber, c.GoogleBooksID, c.OpenLibraryID}, c.Authors, c.Genres) {
		if len(s) > 500 {
			return "a field is too long"
		}
	}
	if len(c.Description) > 20_000 || len(c.Authors) > 50 || len(c.Genres) > 50 || len(c.ISBNs) > 500 || c.Pages < 0 || c.Pages > 100_000 || c.Rating < 0 || c.Rating > 5 {
		return "a field is out of range"
	}
	for i, s := range c.ISBNs {
		n, ok := identify.NormalizeISBN(s)
		if !ok {
			return "not an ISBN"
		}
		c.ISBNs[i] = n
	}
	if c.CoverURL != "" {
		u, err := url.Parse(c.CoverURL)
		if err != nil || u.Scheme != "https" || !slices.Contains(coverHosts, u.Host) {
			return "cover is not from a known book database"
		}
	}
	return ""
}
