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

// Reader looks at a photo of a cover and says what it reads there.
type Reader interface {
	Read(ctx context.Context, jpeg []byte) (Guess, error)
}

type Pipeline struct {
	Stored  Stored
	Sources []Source    // the first one has the best records
	Covers  *AppleBooks // nil: keep the sources' own covers
	Amazon  *Amazon     // nil: no links
	Reader  Reader      // nil: photos are never asked for
}

// Result: Stage is which step found the book (0 barcode, 1 our own books, 2 book databases, 3 the same with one line,
// 4 the photo), or -1.
// Series is what the cover says; the book databases do not know it.
type Result struct {
	Stage        int         `json:"stage"`
	Candidates   []Candidate `json:"candidates"`
	Series       string      `json:"series,omitempty"`
	SeriesNumber string      `json:"seriesNumber,omitempty"`
	Photo        bool        `json:"photo,omitempty"` // not sure from the text alone: send the photo, if there is one
	Title        string      `json:"title,omitempty"` // what was read off the photo, to search with when nothing was found
}

const (
	searchTime = 12 * time.Second // for all outside searches of one photo together
	sureScore  = 0.85             // title and author both match: good enough to stop looking
	plainScore = 0.71             // below this the photo is worth a look: a title without its author reaches 0.7
)

// Identify stops at the first step that finds something. A source that fails counts as finding nothing.
// What the sources return is saved here, so a phone only ever picks a book by id and cannot write book details.
func (p *Pipeline) Identify(ctx context.Context, barcode string, blocks []Block) (Result, error) {
	g := ReadCover(blocks)
	isbn, ok := NormalizeISBN(barcode)
	if !ok {
		isbn, ok = printedISBN(blocks)
	}
	// The back names the author's other books, so its text would find one of those. Only the number and the photo count there.
	back := ok || looksBack(blocks)
	if back && p.Reader != nil {
		g = Guess{Series: g.Series, SeriesNumber: g.SeriesNumber}
	}
	stage, found, err := p.find(ctx, isbn, g)
	log.Printf("identify: isbn %q, back %t, read title %q, author %q, series %q %s; stage %d, %d found", isbn, back, g.Title, g.Author, g.Series, g.SeriesNumber, stage, len(found))
	if err != nil {
		return Result{}, err
	}
	r, err := p.result(ctx, stage, found, g, isbn)
	// A barcode or one of our own books is certain; so are the title and the author together.
	sure := stage == 0 || stage == 1 || slices.ContainsFunc(found, func(c Candidate) bool { return best(c, g.readings()) >= plainScore })
	r.Photo = p.Reader != nil && !sure
	return r, err
}

// IdentifyPhoto is the last step, for when the text on the cover did not say enough. What is read off the photo is only
// used to search: a book that no database knows is not found. When the reading fails, nothing is found either.
func (p *Pipeline) IdentifyPhoto(ctx context.Context, jpeg []byte) (Result, error) {
	var g Guess
	if p.Reader != nil {
		var err error
		if g, err = p.Reader.Read(ctx, jpeg); err != nil {
			log.Print("identify: photo: ", err)
		}
	}
	if short := editionNoise.ReplaceAllString(g.Title, ""); short != g.Title {
		g.Second = short // a subtitle can be glued to the title
	}
	g.All = g.Title + " " + g.Author
	g.addWords(g.All)
	stage, found, err := p.find(ctx, "", g)
	log.Printf("identify: photo: title %q, author %q; stage %d, %d found", g.Title, g.Author, stage, len(found))
	if err != nil {
		return Result{}, err
	}
	if len(found) > 0 {
		stage = 4
	}
	// The author was read with care, so another writer's book of the same name is only shown when there is nothing else.
	if theirs := slices.DeleteFunc(slices.Clone(found), func(c Candidate) bool { return c.byAuthor(g.Author) < 0.5 }); len(theirs) > 0 {
		found = theirs
	}
	r, err := p.result(ctx, stage, found, g, "")
	r.Title = g.Title
	return r, err
}

// result picks the best of what was found, with sharp covers, and makes sure each is one of our own books.
func (p *Pipeline) result(ctx context.Context, stage int, found []Candidate, g Guess, isbn string) (Result, error) {
	r := Result{Stage: stage, Candidates: []Candidate{}, Series: g.Series, SeriesNumber: g.SeriesNumber}
	best := top(found, g.readings(), 5)
	extraCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	link := make(chan string, 1)
	if p.Amazon != nil && len(best) > 0 {
		isbns := best[0].ISBNs
		go func() { link <- p.Amazon.Link(extraCtx, isbn, isbns) }()
	} else {
		link <- ""
	}
	if p.Covers != nil {
		p.Covers.Sharpen(extraCtx, best)
	}
	buy := <-link
	if len(best) > 0 {
		best[0].Amazon = buy
	}
	for _, c := range best {
		if c.BookID == 0 {
			var err error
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
	down := make([]bool, len(p.Sources))
	readings := g.readings()
	// ask puts every question to every source at the same time, because which question suits a cover is not known
	// before, and returns early on a sure answer. A source that failed is left out of the next round.
	ask := func(keep func(Candidate) bool, qs ...Query) (found []Candidate) {
		type answer struct {
			from int
			cs   []Candidate
			err  error
		}
		answers := make(chan answer, len(p.Sources)*len(qs))
		roundCtx, stop := context.WithCancel(searchCtx)
		defer stop()
		asked := 0
		for i, s := range p.Sources {
			if down[i] {
				continue
			}
			for _, q := range qs {
				asked++
				go func() {
					cs, err := s.Search(roundCtx, q)
					answers <- answer{i, cs, err}
				}()
			}
		}
		for range asked {
			a := <-answers
			if a.err != nil {
				log.Print("identify: ", a.err)
				down[a.from] = true
				continue
			}
			for _, c := range a.cs {
				if keep(c) {
					found = append(found, c)
				}
			}
			if slices.ContainsFunc(found, func(c Candidate) bool { return best(c, readings) >= sureScore }) {
				break
			}
		}
		return found
	}

	if isbn, ok := NormalizeISBN(barcode); ok {
		found, err := p.Stored.FindByISBNs(ctx, []string{isbn})
		if err != nil {
			return 0, nil, err
		}
		if len(found) == 0 {
			found = ask(func(Candidate) bool { return true }, Query{ISBN: isbn})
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
	// All the words need no idea of what is the title, and the readings help where one bad word spoils the rest.
	var qs []Query
	if len(g.Words) > 0 {
		qs = append(qs, Query{Text: strings.Join(g.Words[:min(len(g.Words), 12)], " ")})
	}
	for _, r := range readings {
		if r.Title != "" {
			qs = append(qs, Query{Title: r.Title, Author: r.Author})
		}
	}
	good := func(c Candidate) bool { return best(c, readings) >= goodScore }
	stage, found := 2, []Candidate(nil)
	if len(qs) > 0 {
		found = ask(good, qs...)
	}
	if len(found) == 0 && g.Second != "" {
		stage, found = 3, ask(good, Query{Title: g.Second})
	}
	if len(found) == 0 {
		return -1, nil, nil
	}
	// The first source has one full record per book, but only finds it when the title was read without a mistake.
	if b := top(found, readings, 1)[0]; b.OpenLibraryID == "" && len(b.Authors) > 0 {
		found = append(found, ask(good, Query{Title: editionNoise.ReplaceAllString(b.Title, ""), Author: b.Authors[0]})...)
	}
	return stage, found, nil
}

var editionNoise = regexp.MustCompile(`\s*[(\[:].*$|\s+\d{1,2}$`) // "(Deluxe Edition)", ": A Novel", " 01"
