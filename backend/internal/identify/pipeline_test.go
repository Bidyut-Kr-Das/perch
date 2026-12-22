package identify

import (
	"context"
	"errors"
	"hash/crc32"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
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
	asked             []Query
}

func (f *fakeSource) Search(_ context.Context, q Query) ([]Candidate, error) {
	f.asked = append(f.asked, q)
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
		asked   int // searches sent to all sources together
	}{
		"barcode already stored":    {fakeStored{byISBN: quest}, []*fakeSource{{}}, "9780553565690", nil, 0, 1, 0},
		"barcode looked up":         {fakeStored{}, []*fakeSource{{isbn: quest}}, "0-553-56569-9", nil, 0, 1, 1},
		"barcode of something else": {fakeStored{byTitle: quest}, []*fakeSource{{}}, "4006381333931", assassinsQuest, 1, 1, 0},
		"cover already stored":      {fakeStored{byTitle: quest}, []*fakeSource{{}}, "", assassinsQuest, 1, 1, 0},
		"first source down":         {fakeStored{}, []*fakeSource{down, {title: quest}}, "", assassinsQuest, 2, 1, 2},
		"title only":                {fakeStored{}, []*fakeSource{{title: []Candidate{{Title: "Educated"}}}}, "", []Block{{Text: "Educated", Height: .2}}, 2, 1, 1},
		"loose text, junk dropped":  {fakeStored{}, []*fakeSource{{title: []Candidate{other}, text: []Candidate{other, quest[0]}}}, "", assassinsQuest, 3, 1, 3},
		"everything down":           {fakeStored{}, []*fakeSource{down}, "9780553565690", assassinsQuest, -1, 0, 1},
		"blank photo":               {fakeStored{}, []*fakeSource{{}}, "", nil, -1, 0, 0},
	} {
		p := Pipeline{Stored: c.stored}
		for _, s := range c.sources {
			s.asked = nil
			p.Sources = append(p.Sources, s)
		}
		r, err := p.Identify(context.Background(), c.barcode, c.blocks)
		if err != nil {
			t.Fatal(err)
		}
		asked := 0
		for _, s := range c.sources {
			asked += len(s.asked)
		}
		if r.Stage != c.stage || len(r.Candidates) != c.found || r.Candidates == nil || asked != c.asked {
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
	if len(down.asked) != 1 || len(up.asked) != 5 {
		t.Errorf("down asked %d times, up %d", len(down.asked), len(up.asked))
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
