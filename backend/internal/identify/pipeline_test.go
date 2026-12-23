package identify

import (
	"context"
	"errors"
	"hash/crc32"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync"
	"testing"
)

type fakeStored struct{ byISBN, byTitle []Candidate }

// Save numbers books by title, so the same book gets the same id.
func (f fakeStored) Save(_ context.Context, c Candidate) (int64, error) {
	return int64(crc32.ChecksumIEEE([]byte(strings.ToLower(c.Title)))), nil
}

func (f fakeStored) FindByISBNs(context.Context, []string) ([]Candidate, error) { return f.byISBN, nil }
func (f fakeStored) FindByTitleAuthor(context.Context, string, string) ([]Candidate, error) {
	return f.byTitle, nil
}

// fakeSource answers by the kind of query and remembers what it was asked.
type fakeSource struct {
	isbn, title, text []Candidate
	err               error
	mu                sync.Mutex
	asked             int
}

func (f *fakeSource) Search(_ context.Context, q Query) ([]Candidate, error) {
	f.mu.Lock()
	f.asked++
	f.mu.Unlock()
	switch {
	case f.err != nil:
		return nil, f.err
	case q.ISBN != "":
		return f.isbn, nil
	case q.Title != "":
		return f.title, nil
	}
	return f.text, nil
}

func TestPipeline(t *testing.T) {
	quest := []Candidate{{Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}}}
	other := Candidate{Title: "Cooking for Beginners", Authors: []string{"A Chef"}}
	down := &fakeSource{err: errors.New("429")}
	for name, c := range map[string]struct {
		stored  fakeStored
		sources []*fakeSource
		barcode string
		blocks  []Block
		stage   int
		found   int
		outside bool // whether the sources were asked at all
	}{
		"barcode already stored":    {fakeStored{byISBN: quest}, []*fakeSource{{}}, "9780553565690", nil, 0, 1, false},
		"barcode looked up":         {fakeStored{}, []*fakeSource{{isbn: quest}}, "0-553-56569-9", nil, 0, 1, true},
		"barcode of something else": {fakeStored{byTitle: quest}, []*fakeSource{{}}, "4006381333931", assassinsQuest, 1, 1, false},
		"cover already stored":      {fakeStored{byTitle: quest}, []*fakeSource{{}}, "", assassinsQuest, 1, 1, false},
		"first source down":         {fakeStored{}, []*fakeSource{down, {title: quest}}, "", assassinsQuest, 2, 1, true},
		"title only":                {fakeStored{}, []*fakeSource{{title: []Candidate{{Title: "Educated"}}}}, "", []Block{{Text: "Educated", Height: .2}}, 2, 1, true},
		"loose text, junk dropped":  {fakeStored{}, []*fakeSource{{title: []Candidate{other}, text: []Candidate{other, quest[0]}}}, "", assassinsQuest, 2, 1, true},
		"everything down":           {fakeStored{}, []*fakeSource{down}, "9780553565690", assassinsQuest, -1, 0, true},
		"blank photo":               {fakeStored{}, []*fakeSource{{}}, "", nil, -1, 0, false},
	} {
		p := Pipeline{Stored: c.stored}
		for _, s := range c.sources {
			s.asked = 0
			p.Sources = append(p.Sources, s)
		}
		r, err := p.Identify(context.Background(), c.barcode, c.blocks)
		if err != nil {
			t.Fatal(err)
		}
		asked := 0
		for _, s := range c.sources {
			asked += s.asked
		}
		if r.Stage != c.stage || len(r.Candidates) != c.found || r.Candidates == nil || (asked > 0) != c.outside {
			t.Errorf("%s: stage %d, found %d, asked %d", name, r.Stage, len(r.Candidates), asked)
		}
	}
}

func TestPipelineReadsSeriesFromTheCover(t *testing.T) {
	p := Pipeline{Stored: fakeStored{}, Sources: []Source{&fakeSource{title: []Candidate{{Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}}}}}}
	r, _ := p.Identify(context.Background(), "", assassinsQuest)
	if r.Series != "Farseer" || r.SeriesNumber != "3" || r.Candidates[0].BookID == 0 {
		t.Fatalf("%+v", r)
	}
}

// librarySource finds a book only when asked for its real title, as the real ones do.
type librarySource struct{ book Candidate }

func (l librarySource) Search(_ context.Context, q Query) ([]Candidate, error) {
	if strings.EqualFold(q.Title, l.book.Title) {
		return []Candidate{l.book}, nil
	}
	return nil, nil
}

// Famous authors are printed bigger than their titles.
func TestPipelineAuthorBiggerThanTitle(t *testing.T) {
	for title, author := range map[string]string{"The Shining": "STEPHEN KING", "The Firm": "JOHN GRISHAM", "It Ends with Us": "COLLEEN HOOVER"} {
		p := Pipeline{Stored: fakeStored{}, Sources: []Source{librarySource{Candidate{Title: title, Authors: []string{author}}}}}
		r, _ := p.Identify(context.Background(), "", []Block{{Text: author, Top: .1, Height: .15}, {Text: title, Top: .5, Height: .08}})
		if r.Stage != 2 || len(r.Candidates) != 1 {
			t.Errorf("%s: %+v", title, r)
		}
	}
}

// A slow source must not hold up the phone past the total time, nor be asked again.
func TestPipelineAsksAFailedSourceOnce(t *testing.T) {
	down, up := &fakeSource{err: errors.New("timeout")}, &fakeSource{}
	p := Pipeline{Stored: fakeStored{}, Sources: []Source{down, up}}
	if r, err := p.Identify(context.Background(), "9780553565690", assassinsQuest); err != nil || r.Stage != -1 {
		t.Fatalf("%+v %v", r, err)
	}
	if down.asked != 1 || up.asked < 4 {
		t.Errorf("down asked %d times, up %d", down.asked, up.asked)
	}
}

// Google Books can leave out the very number it was asked for; without it the next scan would search again.
func TestPipelineKeepsTheScannedISBN(t *testing.T) {
	p := Pipeline{Stored: fakeStored{}, Sources: []Source{&fakeSource{isbn: []Candidate{{Title: "Assassin's Quest"}}}}}
	r, err := p.Identify(context.Background(), "9780553565690", nil)
	if err != nil || len(r.Candidates) != 1 || !slices.Contains(r.Candidates[0].ISBNs, "9780553565690") {
		t.Fatalf("%+v %v", r, err)
	}
}

// Decorative lettering is often misread. The second source forgives that, and its clean title then finds the
// book in the first one, which has the better record.
func TestPipelineAsksAgainWithTheCleanTitle(t *testing.T) {
	strict := librarySource{Candidate{Title: "Red Rising", Authors: []string{"Pierce Brown"}, OpenLibraryID: "ol"}}
	loose := &fakeSource{title: []Candidate{{Title: "Red Rising 01", Authors: []string{"Pierce Brown"}, GoogleBooksID: "g"}}}
	p := Pipeline{Stored: fakeStored{}, Sources: []Source{strict, loose}}
	r, err := p.Identify(context.Background(), "", []Block{{Text: "RED RISNG", Top: .3, Height: .15}, {Text: "PIERCE BROWN", Top: .8, Height: .06}})
	if err != nil || r.Stage != 2 || len(r.Candidates) != 2 || r.Candidates[0].OpenLibraryID != "ol" {
		t.Fatalf("%+v %v", r, err)
	}
}

func TestPipelineUnreadableTitleWithSeries(t *testing.T) {
	p := Pipeline{Stored: fakeStored{}, Sources: []Source{librarySource{Candidate{Title: "Red Rising", Authors: []string{"Pierce Brown"}}}}}
	r, err := p.Identify(context.Background(), "", redRising)
	if err != nil || len(r.Candidates) != 1 || r.Series != "Red Rising" {
		t.Fatalf("%+v %v", r, err)
	}
}

func TestSharpCovers(t *testing.T) {
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte(`{"results":[
			{"trackName":"RED RISING Omnibus","artistName":"Pierce Brown","artworkUrl100":"https://a/omnibus/100x100bb.jpg"},
			{"trackName":"Red Rising","artistName":"Pierce Brown","artworkUrl100":"https://a/red/100x100bb.jpg"}]}`))
	}))
	defer s.Close()
	cs := []Candidate{
		{Title: "Red Rising (Deluxe Edition)", Authors: []string{"Pierce Brown"}, CoverURL: "small"},
		{Title: "Golden Son", Authors: []string{"Pierce Brown"}, CoverURL: "own"},
		{Title: "Red Rising", Authors: []string{"Someone Else"}, CoverURL: "own"},
	}
	AppleBooks{BaseURL: s.URL}.Sharpen(context.Background(), cs)
	if cs[0].CoverURL != "https://a/red/600x900bb.jpg" || cs[1].CoverURL != "own" || cs[2].CoverURL != "own" {
		t.Fatalf("%+v", cs)
	}
	AppleBooks{BaseURL: "http://127.0.0.1:1"}.Sharpen(context.Background(), cs) // down: nothing changes
}

type sourceFunc func(Query) []Candidate

func (f sourceFunc) Search(_ context.Context, q Query) ([]Candidate, error) { return f(q), nil }

// The biggest line is misread, so it finds nothing and spoils the loose search too; the next biggest is fine.
func TestPipelineTriesTheSecondLine(t *testing.T) {
	src := sourceFunc(func(q Query) []Candidate {
		if q.Title != "HE WHO FIGHTS" {
			return nil
		}
		return []Candidate{{Title: "He Who Fights with Bears", Authors: []string{"Someone Else"}}, {Title: "He Who Fights with Monsters", Authors: []string{"Shirtaloon"}}}
	})
	r, err := (&Pipeline{Stored: fakeStored{}, Sources: []Source{src}}).Identify(context.Background(), "", monsters)
	if err != nil || r.Stage != 3 || len(r.Candidates) != 1 || r.Candidates[0].Title != "He Who Fights with Monsters" {
		t.Fatalf("%+v %v", r, err)
	}
}

// The back of Queste. It names the author's other books, and those must never be the answer.
var backOfQueste = []Block{
	{Text: "Septimus Heap is back in his fourth adventure", Top: .1, Height: .03},
	{Text: "Also by Angie Sage", Top: .6, Height: .025},
	{Text: "Physik", Top: .7, Height: .03},
}

func TestPipelineDoesNotTrustTheBackCover(t *testing.T) {
	long := []Block{{Text: "Physik", Height: .03}, {Text: strings.Repeat("words about the story ", 20), Top: .3, Height: .02}}
	for name, c := range map[string]struct {
		barcode string
		blocks  []Block
	}{
		"no barcode read":        {"", backOfQueste},
		"a barcode nobody knows": {"9780747594147", []Block{{Text: "Physik", Height: .03}}},
		"a page of text":         {"", long},
	} {
		physik := []Candidate{{Title: "Physik", Authors: []string{"Angie Sage"}}}
		p := Pipeline{Stored: fakeStored{byTitle: physik}, Sources: []Source{&fakeSource{title: physik, text: physik}}, Reader: Gemini{}}
		if r, err := p.Identify(context.Background(), c.barcode, c.blocks); err != nil || len(r.Candidates) != 0 || !r.Photo {
			t.Errorf("%s: %+v %v", name, r, err)
		}
	}
}

// The number is printed next to the barcode, and can be read when the bars cannot.
func TestPipelineReadsThePrintedISBN(t *testing.T) {
	for _, line := range []string{"ISBN 978-0-7475-9414-7", "9 780747 594147", "ISBN 0 7475 9414 7", "UK £6.99 ISBN: 9780747594147 >"} {
		p := Pipeline{Stored: fakeStored{}, Sources: []Source{&fakeSource{isbn: []Candidate{{Title: "Queste"}}}}, Reader: Gemini{}}
		r, _ := p.Identify(context.Background(), "", append([]Block{{Text: line, Top: .9}}, backOfQueste...))
		if r.Stage != 0 || len(r.Candidates) != 1 || !slices.Contains(r.Candidates[0].ISBNs, "9780747594147") {
			t.Errorf("%s: %+v", line, r)
		}
	}
}

func TestPrintedISBNIsNotAPhoneNumber(t *testing.T) {
	if n, ok := printedISBN([]Block{{Text: "Call 9000000008"}}); ok {
		t.Error(n)
	}
}
