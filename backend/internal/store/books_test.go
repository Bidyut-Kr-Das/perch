package store_test

import (
	"context"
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
		Series: "Farseer", SeriesNumber: "3", Published: "1997",
	}
}

func TestSaveAndFindBooks(t *testing.T) {
	ctx := context.Background()
	db := testdb.Pool(t)
	id, err := store.SaveBook(ctx, db, quest())
	if err != nil {
		t.Fatal(err)
	}
	check := func(name string, got []identify.Candidate, err error) {
		t.Helper()
		if err != nil || len(got) != 1 || got[0].BookID != id || !slices.Equal(got[0].Authors, []string{"Robin Hobb"}) ||
			got[0].Series != "Farseer" || got[0].SeriesNumber != "3" || got[0].Published != "1997" {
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
	if again, err := store.SaveBook(ctx, db, more); err != nil || again != id {
		t.Fatalf("saved again: %d %v", again, err)
	}
	// The same book from a source that lists only other editions.
	other := quest()
	other.ISBNs = []string{"9780007562275"}
	if again, err := store.SaveBook(ctx, db, other); err != nil || again != id {
		t.Fatalf("other edition: %d %v", again, err)
	}
	got, err = store.FindByISBNs(ctx, db, []string{"9780007562275"})
	check("merged", got, err)
	if len(got[0].ISBNs) != 3 || got[0].Pages != 757 {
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
