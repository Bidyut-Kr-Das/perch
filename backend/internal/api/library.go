package api

import (
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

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
	// Only an id: book details come from the book databases, so one phone cannot change a book for everyone.
	var in struct {
		BookID                       int64
		Status, Series, SeriesNumber string
	}
	if !readJSON(w, r, &in) {
		return
	}
	if in.Status == "" {
		in.Status = "want"
	}
	switch {
	case in.BookID == 0:
		writeErr(w, http.StatusBadRequest, "bookId is needed")
		return
	case !store.ValidStatus(in.Status):
		writeErr(w, http.StatusBadRequest, "unknown status")
		return
	case !validText(&in.Series) || !validText(&in.SeriesNumber):
		writeErr(w, http.StatusBadRequest, "series is too long")
		return
	}
	s, created, err := store.AddToShelf(r.Context(), d.DB, auth.UserID(r.Context()), in.BookID, in.Status, in.Series, in.SeriesNumber, today())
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
	case !validText(p.Series) || !validText(p.SeriesNumber):
		writeErr(w, http.StatusBadRequest, "series is too long")
	case p.Cover != nil && *p.Cover != "" && !identify.KnownCover(*p.Cover):
		writeErr(w, http.StatusBadRequest, "not a cover from a book database")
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
	t, err := time.Parse(time.DateOnly, *s)
	return err == nil && t.Year() > 0 // Postgres has no year 0
}

// validText: short, and without the zero byte Postgres refuses.
func validText(s *string) bool {
	return s == nil || utf8.RuneCountInString(*s) <= 200 && !strings.Contains(*s, "\x00")
}
