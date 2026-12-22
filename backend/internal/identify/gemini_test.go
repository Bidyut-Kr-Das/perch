package identify

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestGeminiReadsACover(t *testing.T) {
	var asked []string
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		asked = append(asked, r.URL.Path)
		b, _ := io.ReadAll(r.Body)
		if r.Header.Get("x-goog-api-key") != "k" || strings.Contains(r.URL.String(), "k=") || !json.Valid(b) || !strings.Contains(string(b), `"anBlZw=="`) {
			t.Errorf("request: %s %s", r.URL, b)
		}
		if len(asked) == 1 { // busy: the next model is asked
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		w.Write([]byte(`{"candidates":[{"content":{"parts":[{"text":"{\"title\":\"Dungeon Crawler Carl\",\"author\":\"Matt Dinniman\",\"series\":\"Dungeon Crawler Carl\",\"seriesNumber\":\"null\"}"}]}}]}`))
	}))
	defer s.Close()
	g, err := Gemini{BaseURL: s.URL, Key: "k"}.Read(context.Background(), []byte("jpeg"))
	if err != nil || g.Title != "Dungeon Crawler Carl" || g.Author != "Matt Dinniman" || g.SeriesNumber != "" || len(asked) != 2 || asked[0] == asked[1] {
		t.Fatalf("%+v %v %v", g, err, asked)
	}
	// No credit, no answer, nonsense: an error, never a panic.
	for _, body := range []string{``, `{}`, `{"candidates":[{"content":{}}]}`, `{"candidates":[{"content":{"parts":[{"text":"sorry"}]}}]}`} {
		s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.Write([]byte(body)) }))
		if _, err := (Gemini{BaseURL: s.URL, Key: "k"}).Read(context.Background(), nil); err == nil {
			t.Errorf("%q: no error", body)
		}
		s.Close()
	}
}

type fakeReader struct {
	g   Guess
	err error
}

func (f fakeReader) Read(context.Context, []byte) (Guess, error) { return f.g, f.err }

func TestPipelinePhoto(t *testing.T) {
	book := Candidate{Title: "Dungeon Crawler Carl", Authors: []string{"Matt Dinniman"}}
	src := []Source{librarySource{book}}
	read := fakeReader{g: Guess{Title: "Dungeon Crawler Carl", Author: "Matt Dinniman"}}

	// The text alone is not enough: the phone is asked for the photo, but only when there is somebody to look at it.
	for _, c := range []struct {
		reader Reader
		blocks []Block
		want   bool
	}{{read, carl, true}, {nil, carl, false}, {read, nil, true}, {read, []Block{{"Dungeon Crawler Carl", .1, .1, .2}, {"MATT DINNIMAN", .8, .1, .1}}, false}} {
		r, err := (&Pipeline{Stored: fakeStored{}, Sources: src, Reader: c.reader}).Identify(context.Background(), "", c.blocks)
		if err != nil || r.Photo != c.want {
			t.Errorf("%v: %+v %v", c.blocks, r, err)
		}
	}

	r, err := (&Pipeline{Stored: fakeStored{}, Sources: src, Reader: read}).IdentifyPhoto(context.Background(), nil)
	if err != nil || r.Stage != 4 || len(r.Candidates) != 1 || r.Candidates[0].BookID == 0 || r.Photo {
		t.Fatalf("%+v %v", r, err)
	}
	// The AI sometimes glues the subtitle to the title.
	read.g.Title += ": The Beginning"
	if r, err = (&Pipeline{Stored: fakeStored{}, Sources: src, Reader: read}).IdentifyPhoto(context.Background(), nil); err != nil || len(r.Candidates) != 1 {
		t.Fatalf("subtitle: %+v %v", r, err)
	}
	read.g.Title = book.Title
	// A stranger's book with the very same title does not come before one by the author on the cover.
	mixed := []Source{&fakeSource{title: []Candidate{{Title: "Dungeon Crawler Carl", Authors: []string{"Easy Reads"}}, {Title: "Dungeon Crawler Carl, Vol. 1 (Graphic Novel)", Authors: book.Authors}}}}
	if r, _ = (&Pipeline{Stored: fakeStored{}, Sources: mixed, Reader: read}).IdentifyPhoto(context.Background(), nil); len(r.Candidates) != 1 || r.Candidates[0].Authors[0] != "Matt Dinniman" {
		t.Fatalf("author: %+v", r)
	}
	// A book that no database knows is never made up from the AI's answer; what it read only helps the reader search.
	r, err = (&Pipeline{Stored: fakeStored{}, Reader: read}).IdentifyPhoto(context.Background(), nil)
	if err != nil || r.Stage != -1 || len(r.Candidates) != 0 || r.Title != "Dungeon Crawler Carl" {
		t.Fatalf("%+v %v", r, err)
	}
	// Without credit or connection the scan goes on as if the AI found nothing.
	for _, reader := range []Reader{nil, fakeReader{err: errors.New("status 402")}, fakeReader{}} {
		r, err = (&Pipeline{Stored: fakeStored{}, Sources: src, Reader: reader}).IdentifyPhoto(context.Background(), nil)
		if err != nil || r.Stage != -1 || r.Candidates == nil {
			t.Fatalf("%+v %v", r, err)
		}
	}
}
