package identify

import (
	"context"
	"log"
	"slices"
	"strings"
)

// Stored is our own database of books that someone has added before.
type Stored interface {
	FindByISBNs(ctx context.Context, isbns []string) ([]Candidate, error)
	FindByTitleAuthor(ctx context.Context, title, author string) ([]Candidate, error)
}

type Pipeline struct {
	Stored  Stored
	Sources []Source // asked in order
}

// Result: Stage is which step found the book (0 barcode, 1 our own books, 2 title and author, 3 loose text), or -1.
type Result struct {
	Stage      int         `json:"stage"`
	Candidates []Candidate `json:"candidates"`
}

// Identify stops at the first step that finds something. A failing database or source counts as finding nothing.
func (p *Pipeline) Identify(ctx context.Context, barcode string, blocks []Block) Result {
	g := ReadCover(blocks)
	if isbn, ok := NormalizeISBN(barcode); ok {
		found, err := p.Stored.FindByISBNs(ctx, []string{isbn})
		if err != nil {
			log.Print("identify: ", err)
		}
		if len(found) == 0 {
			found = p.search(ctx, Query{ISBN: isbn}, func(Candidate) bool { return true })
		}
		if len(found) > 0 {
			return result(0, found, g)
		}
	}
	// The title alone is not enough here: a stored book of the same name could hide the right one.
	if g.Title != "" && g.Author != "" {
		found, err := p.Stored.FindByTitleAuthor(ctx, g.Title, g.Author)
		if err != nil {
			log.Print("identify: ", err)
		}
		if len(found) > 0 {
			return result(1, found, g)
		}
	}
	good := func(c Candidate) bool { return Score(c, g) >= goodScore }
	if g.Title != "" {
		if found := p.search(ctx, Query{Title: g.Title, Author: g.Author}, good); len(found) > 0 {
			return result(2, found, g)
		}
	}
	if len(g.Words) > 0 {
		if found := p.search(ctx, Query{Text: strings.Join(g.Words[:min(len(g.Words), 12)], " ")}, good); len(found) > 0 {
			return result(3, found, g)
		}
	}
	return Result{Stage: -1, Candidates: []Candidate{}}
}

// search returns what the first helpful source has.
func (p *Pipeline) search(ctx context.Context, q Query, keep func(Candidate) bool) []Candidate {
	for _, s := range p.Sources {
		cs, err := s.Search(ctx, q)
		if err != nil {
			log.Print("identify: ", err)
			continue
		}
		if cs = slices.DeleteFunc(slices.Clone(cs), func(c Candidate) bool { return !keep(c) }); len(cs) > 0 {
			return cs
		}
	}
	return nil
}

func result(stage int, found []Candidate, g Guess) Result {
	top := Top(found, g, 5)
	// Neither source knows about series, but the cover often says.
	for i := range top {
		if g.Series != "" && top[i].Series == "" && similar(top[i].Title, g.Title) > 0.8 {
			top[i].Series, top[i].SeriesNumber = g.Series, g.SeriesNumber
		}
	}
	return Result{Stage: stage, Candidates: top}
}
