package identify

import (
	"context"
	"net/http"
	"net/http/httptest"
	"net/url"
	"slices"
	"testing"
)

func TestNormalizeISBN(t *testing.T) {
	for in, want := range map[string]string{
		"0-553-56569-9":     "9780553565690",
		"978-0-553-56569-0": "9780553565690",
		"9780553565690":     "9780553565690",
		"043942089X":        "9780439420891",
		"9780553565691":     "", // wrong check digit
		"0553565690":        "", // wrong check digit
		"4006381333931":     "", // a valid barcode, but not a book
		"":                  "",
	} {
		if got, ok := NormalizeISBN(in); got != want || ok != (want != "") {
			t.Errorf("%q: %q %v", in, got, ok)
		}
	}
}

// serve answers every request with a fixture and remembers the last query.
func serve(t *testing.T, status int, fixture string) (string, *url.Values) {
	t.Helper()
	last := &url.Values{}
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		*last = r.URL.Query()
		if status != 200 {
			w.WriteHeader(status)
			return
		}
		http.ServeFile(w, r, "testdata/"+fixture)
	}))
	t.Cleanup(s.Close)
	return s.URL, last
}

func checkQuest(t *testing.T, got []Candidate, err error) {
	t.Helper()
	if err != nil || len(got) != 1 {
		t.Fatalf("%v %v", got, err)
	}
	c := got[0]
	if c.Title != "Assassin's Quest" || !slices.Equal(c.Authors, []string{"Robin Hobb"}) || c.Pages != 757 ||
		!slices.Contains(c.ISBNs, "9780553565690") || slices.Contains(c.ISBNs, "0553565699") {
		t.Fatalf("%+v", c)
	}
}

func TestGoogleBooksSearch(t *testing.T) {
	base, last := serve(t, 200, "googlebooks_search.json")
	g := GoogleBooks{BaseURL: base, Key: "k"}
	got, err := g.Search(context.Background(), Query{Title: "Assassin's Quest", Author: "Robin Hobb"})
	checkQuest(t, got, err)
	if got[0].CoverURL != "https://books.google.com/t?id=gb1&zoom=1&fife=w800" || got[0].Published != "1998-01-05" || got[0].GoogleBooksID != "gb1" {
		t.Errorf("%+v", got[0])
	}
	if q := last.Get("q"); q != `intitle:"Assassin's Quest" inauthor:"Robin Hobb"` || last.Get("key") != "k" {
		t.Errorf("query %v", *last)
	}
	g.Search(context.Background(), Query{ISBN: "9780553565690"})
	if q := last.Get("q"); q != "isbn:9780553565690" {
		t.Errorf("isbn query %q", q)
	}
	g.Search(context.Background(), Query{Title: "Educated"})
	if q := last.Get("q"); q != `intitle:"Educated"` {
		t.Errorf("title only %q", q)
	}
}

func TestOpenLibrarySearch(t *testing.T) {
	base, last := serve(t, 200, "openlibrary_search.json")
	o := OpenLibrary{BaseURL: base}
	got, err := o.Search(context.Background(), Query{Title: "Assassin's Quest", Author: "Robin Hobb"})
	checkQuest(t, got, err)
	if got[0].CoverURL != "https://covers.openlibrary.org/b/id/368112-L.jpg" || got[0].Published != "1997" || got[0].OpenLibraryID != "/works/OL2707231W" {
		t.Errorf("%+v", got[0])
	}
	if last.Get("title") != "Assassin's Quest" || last.Get("author") != "Robin Hobb" {
		t.Errorf("query %v", *last)
	}
	o.Search(context.Background(), Query{Text: "farseer quest"})
	if last.Get("q") != "farseer quest" || last.Has("title") {
		t.Errorf("text query %v", *last)
	}
}

func TestSourceErrors(t *testing.T) {
	base, _ := serve(t, 429, "")
	for _, s := range []Source{GoogleBooks{BaseURL: base}, OpenLibrary{BaseURL: base}} {
		if _, err := s.Search(context.Background(), Query{Title: "x"}); err == nil {
			t.Errorf("%T: a 429 gave no error", s)
		}
	}
}

func TestGoogleBooksPrefersEnglish(t *testing.T) {
	var asked []string
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		lang := r.URL.Query().Get("langRestrict")
		asked = append(asked, lang)
		if lang == "en" { // no English edition
			w.Write([]byte(`{"totalItems":0}`))
			return
		}
		http.ServeFile(w, r, "testdata/googlebooks_search.json")
	}))
	defer s.Close()
	got, err := GoogleBooks{BaseURL: s.URL}.Search(context.Background(), Query{Title: "x"})
	if err != nil || len(got) != 1 || !slices.Equal(asked, []string{"en", ""}) {
		t.Fatalf("%v %v asked %v", got, err, asked)
	}
}
