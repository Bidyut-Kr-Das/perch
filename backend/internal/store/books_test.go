package store_test

import (
	"context"
	"fmt"
	"slices"
	"sync"
	"testing"

	"perch/backend/internal/identify"
	"perch/backend/internal/store"
	"perch/backend/internal/testdb"
)

func quest() identify.Candidate {
	return identify.Candidate{
		Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}, ISBNs: []string{"9780553565690"},
		Published: "1997",
	}
}

func TestSaveAndFindBooks(t *testing.T) {
	ctx := context.Background()
	db := testdb.Pool(t)
	blurry := quest()
	blurry.CoverURL = "https://books.google.com/blurry"
	id, err := store.SaveBook(ctx, db, blurry)
	if err != nil {
		t.Fatal(err)
	}
	check := func(name string, got []identify.Candidate, err error) {
		t.Helper()
		if err != nil || len(got) != 1 || got[0].BookID != id || !slices.Equal(got[0].Authors, []string{"Robin Hobb"}) ||
			got[0].Published != "1997" {
			t.Fatalf("%s: %+v %v", name, got, err)
		}
	}
	got, err := store.FindByISBNs(ctx, db, []string{"9780553565690"})
	check("isbn", got, err)
	isbn, _ := identify.NormalizeISBN("0-553-56569-9")
	got, err = store.FindByISBNs(ctx, db, []string{isbn})
	check("isbn-10", got, err)
	got, err = store.FindByTitleAuthor(ctx, db, "assassin's quest", "ROBIN HOBB")
	check("title and author", got, err)
	got, err = store.FindByTitleAuthor(ctx, db, "Assassin's Quest", "")
	check("title only", got, err)
	if got, err := store.FindByTitleAuthor(ctx, db, "Assassin's Quest", "Someone Else"); err != nil || len(got) != 0 {
		t.Fatalf("other author: %+v %v", got, err)
	}

	// Another edition fills the gaps and adds its ISBN, but never overwrites what is known.
	more := quest()
	more.ISBNs = []string{"9780553565690", "9780006480112"}
	more.Pages, more.Published = 757, "2015"
	more.CoverURL = "https://is1-ssl.mzstatic.com/x/600x900bb.jpg"
	if again, err := store.SaveBook(ctx, db, more); err != nil || again != id {
		t.Fatalf("saved again: %d %v", again, err)
	}
	// The same book from a source that lists only other editions.
	other := quest()
	other.ISBNs = []string{"9780007562275"}
	other.CoverURL = "https://books.google.com/blurry"
	if again, err := store.SaveBook(ctx, db, other); err != nil || again != id {
		t.Fatalf("other edition: %d %v", again, err)
	}
	got, err = store.FindByISBNs(ctx, db, []string{"9780007562275"})
	check("merged", got, err)
	if len(got[0].ISBNs) != 3 || got[0].Pages != 757 || got[0].CoverURL != more.CoverURL {
		t.Fatalf("merged: %+v", got[0])
	}
}

func TestSaveBookTwiceAtOnce(t *testing.T) {
	ctx := context.Background()
	db := testdb.Pool(t)
	ids := make([]int64, 4)
	var wg sync.WaitGroup
	for i := range ids {
		wg.Go(func() {
			id, err := store.SaveBook(ctx, db, quest())
			if err != nil {
				t.Error(err)
			}
			ids[i] = id
		})
	}
	wg.Wait()
	if slices.Min(ids) != slices.Max(ids) {
		t.Fatalf("one book became several: %v", ids)
	}
}

func TestSaveBookOddRecords(t *testing.T) {
	ctx := context.Background()
	db := testdb.Pool(t)
	save := func(c identify.Candidate) int64 {
		t.Helper()
		id, err := store.SaveBook(ctx, db, c)
		if err != nil {
			t.Fatal(err)
		}
		return id
	}
	beowulf := identify.Candidate{Title: "Beowulf"}
	if save(beowulf) != save(beowulf) {
		t.Error("a book without author or ISBN was stored twice")
	}
	heaney := identify.Candidate{Title: "Beowulf", Authors: []string{" Seamus Heaney "}}
	if save(heaney) == save(beowulf) {
		t.Error("a translation merged into the book without an author")
	}
	if got, err := store.FindByTitleAuthor(ctx, db, "Beowulf", "Seamus Heaney"); err != nil || len(got) != 1 {
		t.Errorf("author not trimmed: %v %v", got, err)
	}
	wrong := quest()
	wrong.Title, wrong.Authors = "Cooking for Beginners", []string{"A Chef"}
	if save(quest()) == save(wrong) {
		t.Error("one shared ISBN merged two different books")
	}
	// Pride and Prejudice has thousands of editions.
	classic := identify.Candidate{Title: "Pride and Prejudice", Authors: []string{"Jane Austen"}}
	for i := range 4000 {
		classic.ISBNs = append(classic.ISBNs, fmt.Sprintf("978%010d", i))
	}
	if save(classic) != save(classic) {
		t.Error("a classic was stored twice")
	}
}
