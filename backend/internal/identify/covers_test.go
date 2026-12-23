package identify

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestOtherCovers(t *testing.T) {
	web := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case strings.HasSuffix(r.URL.Path, "/works/OL1W/editions.json"):
			fmt.Fprint(w, `{"entries":[{"covers":[7,-1],"languages":[{"key":"/languages/eng"}]},{"covers":[8]},{"covers":[9],"languages":[{"key":"/languages/ger"}]},{}]}`)
		case strings.HasSuffix(r.URL.Path, "/search"):
			fmt.Fprint(w, `{"results":[{"trackName":"Queste","artistName":"Angie Sage","artworkUrl100":"https://x.mzstatic.com/100x100bb.jpg"},{"trackName":"Physik","artistName":"Angie Sage","artworkUrl100":"https://y.mzstatic.com/100x100bb.jpg"}]}`)
		default:
			fmt.Fprint(w, `{"docs":[]}`)
		}
	}))
	defer web.Close()
	sage := []string{"Angie Sage"}
	p := Pipeline{Covers: &AppleBooks{BaseURL: web.URL}, Sources: []Source{OpenLibrary{BaseURL: web.URL}, &fakeSource{err: errors.New("429")}, &fakeSource{title: []Candidate{
		{Title: "Septimus Heap, Book Four: Queste", Authors: sage, CoverURL: "google"},
		{Title: "Queste", Authors: sage, CoverURL: "now"},
		{Title: "Queste", Authors: sage},
		{Title: "Physik", Authors: sage, CoverURL: "another book"},
		{Title: "Queste", Authors: []string{"Somebody Else"}, CoverURL: "another writer"},
	}}}}
	got := p.OtherCovers(context.Background(), Candidate{Title: "Queste", Authors: sage, CoverURL: "now", OpenLibraryID: "/works/OL1W"})
	want := "[now https://x.mzstatic.com/600x900bb.jpg https://covers.openlibrary.org/b/id/7-L.jpg https://covers.openlibrary.org/b/id/8-L.jpg google]"
	if fmt.Sprint(got) != want {
		t.Errorf("got  %v\nwant %s", got, want)
	}
}
