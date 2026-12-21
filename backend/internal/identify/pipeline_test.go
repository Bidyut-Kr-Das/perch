package identify

import (
	"context"
	"errors"
	"testing"
)

type fakeStored struct{ byISBN, byTitle []Candidate }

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
		"loose text, junk dropped":  {fakeStored{}, []*fakeSource{{title: []Candidate{other}, text: []Candidate{other, quest[0]}}}, "", assassinsQuest, 3, 1, 2},
		"everything down":           {fakeStored{}, []*fakeSource{down}, "9780553565690", assassinsQuest, -1, 0, 3},
		"blank photo":               {fakeStored{}, []*fakeSource{{}}, "", nil, -1, 0, 0},
	} {
		p := Pipeline{Stored: c.stored}
		for _, s := range c.sources {
			s.asked = nil
			p.Sources = append(p.Sources, s)
		}
		r := p.Identify(context.Background(), c.barcode, c.blocks)
		asked := 0
		for _, s := range c.sources {
			asked += len(s.asked)
		}
		if r.Stage != c.stage || len(r.Candidates) != c.found || r.Candidates == nil || asked != c.asked {
			t.Errorf("%s: stage %d, found %d, asked %d", name, r.Stage, len(r.Candidates), asked)
		}
	}
}

func TestPipelineAddsSeriesFromTheCover(t *testing.T) {
	p := Pipeline{Stored: fakeStored{}, Sources: []Source{&fakeSource{title: []Candidate{{Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}}}}}}
	r := p.Identify(context.Background(), "", assassinsQuest)
	if c := r.Candidates[0]; c.Series != "Farseer" || c.SeriesNumber != "3" {
		t.Fatalf("%+v", c)
	}
}
