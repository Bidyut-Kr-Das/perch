package identify

import (
	"context"
	"log"
	"regexp"
	"slices"
	"strings"
	"time"
)

// Stored is our own database of books, shared by everyone.
type Stored interface {
	FindByISBNs(ctx context.Context, isbns []string) ([]Candidate, error)
	FindByTitleAuthor(ctx context.Context, title, author string) ([]Candidate, error)
	Save(ctx context.Context, c Candidate) (int64, error)
}

type Pipeline struct {
	Stored  Stored
	Sources []Source    // asked in order
	Covers  *AppleBooks // nil: keep the sources' own covers
}

// Result: Stage is which step found the book (0 barcode, 1 our own books, 2 title and author, 3 loose text), or -1.
// Series is what the cover says; the book databases do not know it.
type Result struct {
	Stage        int         `json:"stage"`
	Candidates   []Candidate `json:"candidates"`
	Series       string      `json:"series,omitempty"`
	SeriesNumber string      `json:"seriesNumber,omitempty"`
}

const (
	searchTime = 12 * time.Second // for all outside searches of one photo together
	sureScore  = 0.85             // good enough to stop looking
)

// Identify stops at the first step that finds something. A source that fails counts as finding nothing.
// What the sources return is saved here, so a phone only ever picks a book by id and cannot write book details.
func (p *Pipeline) Identify(ctx context.Context, barcode string, blocks []Block) (Result, error) {
	g := ReadCover(blocks)
	stage, found, err := p.find(ctx, barcode, g)
	log.Printf("identify: read title %q, author %q, series %q %s; stage %d, %d found", g.Title, g.Author, g.Series, g.SeriesNumber, stage, len(found))
	if err != nil {
		return Result{}, err
	}
	r := Result{Stage: stage, Candidates: []Candidate{}, Series: g.Series, SeriesNumber: g.SeriesNumber}
	best := top(found, g.readings(), 5)
	if p.Covers != nil {
		coverCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
		p.Covers.Sharpen(coverCtx, best)
		cancel()
	}
	for _, c := range best {
		if c.BookID == 0 {
			if c.BookID, err = p.Stored.Save(ctx, c); err != nil {
				return Result{}, err
			}
		}
		// Two search hits can turn out to be one stored book.
		if !slices.ContainsFunc(r.Candidates, func(o Candidate) bool { return o.BookID == c.BookID }) {
			r.Candidates = append(r.Candidates, c)
		}
	}
	return r, nil
}

func (p *Pipeline) find(ctx context.Context, barcode string, g Guess) (int, []Candidate, error) {
	searchCtx, cancel := context.WithTimeout(ctx, searchTime)
	defer cancel()
	working := slices.Clone(p.Sources)
	// search returns what the first helpful source has. One that failed is not asked again for this photo.
	search := func(q Query, keep func(Candidate) bool) []Candidate {
		for i := 0; i < len(working); {
			cs, err := working[i].Search(searchCtx, q)
			if err != nil {
				log.Print("identify: ", err)
				working = slices.Delete(working, i, i+1)
				continue
			}
			i++
			if cs = slices.DeleteFunc(slices.Clone(cs), func(c Candidate) bool { return !keep(c) }); len(cs) > 0 {
				return cs
			}
		}
		return nil
	}

	if isbn, ok := NormalizeISBN(barcode); ok {
		found, err := p.Stored.FindByISBNs(ctx, []string{isbn})
		if err != nil {
			return 0, nil, err
		}
		if len(found) == 0 {
			found = search(Query{ISBN: isbn}, func(Candidate) bool { return true })
			for i := range found {
				if !slices.Contains(found[i].ISBNs, isbn) {
					found[i].ISBNs = append(found[i].ISBNs, isbn)
				}
			}
		}
		if len(found) > 0 {
			return 0, found, nil
		}
	}
	readings := g.readings()
	for _, r := range readings {
		// The title alone is not enough here: a stored book of the same name could hide the right one.
		if r.Title == "" || r.Author == "" {
			continue
		}
		found, err := p.Stored.FindByTitleAuthor(ctx, r.Title, r.Author)
		if err != nil {
			return 0, nil, err
		}
		if len(found) > 0 {
			return 1, found, nil
		}
	}
	good := func(c Candidate) bool { return best(c, readings) >= goodScore }
	var found []Candidate
	for _, r := range readings {
		if r.Title == "" {
			continue
		}
		found = append(found, search(Query{Title: r.Title, Author: r.Author}, good)...)
		// Books about Stephen King are also called "Stephen King", so an unsure hit does not stop the second reading.
		if slices.ContainsFunc(found, func(c Candidate) bool { return best(c, readings) >= sureScore }) {
			break
		}
	}
	// again looks for the best hit in the first source under its clean title, unless it came from there. The first
	// source has one full record per book, but only finds it when the title was read without a mistake.
	again := func(found []Candidate) []Candidate {
		b := top(found, readings, 1)[0]
		if len(working) < 2 || b.OpenLibraryID != "" || len(b.Authors) == 0 {
			return nil
		}
		cs, err := working[0].Search(searchCtx, Query{Title: editionNoise.ReplaceAllString(b.Title, ""), Author: b.Authors[0]})
		if err != nil {
			log.Print("identify: ", err)
		}
		return slices.DeleteFunc(slices.Clone(cs), func(c Candidate) bool { return !good(c) })
	}
	if len(found) > 0 {
		return 2, append(found, again(found)...), nil
	}
	// One misread word can spoil the loose search; the second biggest text alone may still be the title, or part of it.
	for _, q := range []Query{{Text: strings.Join(g.Words[:min(len(g.Words), 12)], " ")}, {Title: g.Second}} {
		if q == (Query{}) {
			continue
		}
		if found = search(q, good); len(found) > 0 {
			return 3, append(found, again(found)...), nil
		}
	}
	return -1, nil, nil
}

var editionNoise = regexp.MustCompile(`\s*[(\[:].*$|\s+\d{1,2}$`) // "(Deluxe Edition)", ": A Novel", " 01"
