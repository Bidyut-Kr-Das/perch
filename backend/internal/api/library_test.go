package api_test

import (
	"context"
	"fmt"
	"testing"

	"perch/backend/internal/api"
	"perch/backend/internal/identify"
	"perch/backend/internal/store"
	"perch/backend/internal/testdb"
)

func TestLibraryFlow(t *testing.T) {
	db := testdb.Pool(t)
	h := api.Routes(api.Deps{Codes: []string{accessCode}, DB: db})
	a, b := register(t, h), register(t, h)
	book, err := store.SaveBook(context.Background(), db, identify.Candidate{Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}})
	if err != nil {
		t.Fatal(err)
	}
	add := fmt.Sprintf(`{"bookId":%d,"series":"Farseer","seriesNumber":"3"`, book)
	list := func(secret string) (got []store.Shelf) {
		t.Helper()
		if code := call(t, h, "GET", "/v1/library", secret, "", &got); code != 200 || got == nil {
			t.Fatalf("list: %d %v", code, got)
		}
		return got
	}
	if len(list(a)) != 0 {
		t.Fatal("a new Library is not empty")
	}

	var first, again, patched store.Shelf
	if code := call(t, h, "POST", "/v1/library", a, add+"}", &first); code != 201 || first.Status != "want" || *first.Series != "Farseer" || first.Book.Title != "Assassin's Quest" {
		t.Fatalf("add: %d %+v", code, first)
	}
	if code := call(t, h, "POST", "/v1/library", a, add+`,"status":"reading"}`, &again); code != 200 || again.ID != first.ID || again.Status != "want" {
		t.Fatalf("add again: %d %+v", code, again)
	}
	if n := len(list(a)); n != 1 {
		t.Fatalf("%d entries", n)
	}

	path := fmt.Sprintf("/v1/library/%d", first.ID)
	if code := call(t, h, "PATCH", path, a, `{"status":"reading","currentPage":120,"rating":4}`, &patched); code != 200 ||
		patched.StartedOn == nil || patched.FinishedOn != nil || *patched.CurrentPage != 120 || *patched.Rating != 4 {
		t.Fatalf("patch: %d %+v", code, patched)
	}
	// Advanced: dates typed by the reader win over the automatic ones. Empty clears.
	if code := call(t, h, "PATCH", path, a, `{"status":"read","startedOn":"2026-01-02","finishedOn":"2026-02-03"}`, &patched); code != 200 ||
		*patched.StartedOn != "2026-01-02" || *patched.FinishedOn != "2026-02-03" || *patched.CurrentPage != 120 {
		t.Fatalf("dates: %d %+v", code, patched)
	}
	if code := call(t, h, "PATCH", path, a, `{"finishedOn":"","rating":0,"seriesNumber":"","series":"The Farseer Trilogy"}`, &patched); code != 200 ||
		patched.FinishedOn != nil || patched.Rating != nil || patched.SeriesNumber != nil || *patched.Series != "The Farseer Trilogy" {
		t.Fatalf("clear: %d %+v", code, patched)
	}
	for _, bad := range []string{`{"status":"finished"}`, `{"rating":6}`, `{"currentPage":-1}`, `{"startedOn":"yesterday"}`, `{"startedOn":"0000-01-01"}`, `{"series":"a\u0000b"}`} {
		if code := call(t, h, "PATCH", path, a, bad, nil); code != 400 {
			t.Errorf("%s: %d", bad, code)
		}
	}

	// b cannot see or touch a's entry.
	before := list(a)[0]
	if code := call(t, h, "PATCH", path, b, `{"status":"dropped"}`, nil); code != 404 {
		t.Errorf("patch by another user: %d", code)
	}
	if code := call(t, h, "DELETE", path, b, "", nil); code != 404 {
		t.Errorf("delete by another user: %d", code)
	}
	if after := list(a)[0]; after.Status != before.Status || len(list(b)) != 0 {
		t.Errorf("another user got through: %+v", after)
	}

	// The same book is shared, each shelf is personal.
	if code := call(t, h, "POST", "/v1/library", b, fmt.Sprintf(`{"bookId":%d,"status":"read"}`, first.BookID), &again); code != 201 || again.FinishedOn != nil || again.Series != nil {
		t.Fatalf("b adds: %d %+v", code, again)
	}
	var books int
	if err := db.QueryRow(context.Background(), "select count(*) from books").Scan(&books); err != nil || books != 1 {
		t.Fatalf("%d books, %v", books, err)
	}
	if code := call(t, h, "DELETE", path, a, "", nil); code != 204 {
		t.Errorf("delete: %d", code)
	}
	if len(list(a)) != 0 || len(list(b)) != 1 {
		t.Error("delete touched the wrong shelf")
	}
	if code := call(t, h, "DELETE", path, a, "", nil); code != 404 {
		t.Errorf("delete twice: %d", code)
	}
	if code := call(t, h, "PATCH", "/v1/library/abc", a, `{}`, nil); code != 404 {
		t.Errorf("odd id: %d", code)
	}
}

func TestAddRejects(t *testing.T) {
	db := testdb.Pool(t)
	h := api.Routes(api.Deps{Codes: []string{accessCode}, DB: db})
	secret := register(t, h)
	for body, want := range map[string]int{
		`{}`:                               400,
		`{"bookId":999999}`:                404,
		`{"bookId":1,"status":"finished"}`: 400,
		// A phone cannot write book details, even for a real ISBN.
		`{"candidate":{"title":"Fake","isbns":["9780553565690"]}}`: 400,
	} {
		if code := call(t, h, "POST", "/v1/library", secret, body, nil); code != want {
			t.Errorf("%s: %d, want %d", body, code, want)
		}
	}
	var n int
	if err := db.QueryRow(context.Background(), "select count(*) from books").Scan(&n); err != nil || n != 0 {
		t.Errorf("%d books written, %v", n, err)
	}
}
