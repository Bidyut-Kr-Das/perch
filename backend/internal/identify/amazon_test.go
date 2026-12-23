package identify

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestAmazonLink(t *testing.T) {
	const page = "https://www.amazon.in/dp/"
	status := map[string]int{"0747594147": 200, "0061672106": 404, "8172234988": 200, "1408830884": 503}
	web := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(status[strings.TrimPrefix(r.URL.Path, "/dp/")])
	}))
	defer web.Close()
	a := Amazon{BaseURL: web.URL}
	for name, c := range map[string]struct {
		scanned string
		others  []string
		want    string
	}{
		"the scanned edition":               {"9780747594147", []string{"9788172234980"}, page + "0747594147"},
		"scanned, but Amazon does not say":  {"9781408830888", nil, page + "1408830884"},
		"scanned, not sold: another one":    {"9780061672106", []string{"9780747594147"}, page + "0747594147"},
		"an Indian edition first":           {"", []string{"9780747594147", "9788172234980"}, page + "8172234988"},
		"nothing is certain":                {"", []string{"9780061672106", "9781408830888"}, ""},
		"other languages, and no short one": {"", []string{"9783446241435", "9791032305690"}, ""},
	} {
		if got := a.Link(context.Background(), c.scanned, c.others); got != c.want {
			t.Errorf("%s: %q", name, got)
		}
	}
	p := Pipeline{Stored: fakeStored{byISBN: []Candidate{{Title: "Queste"}}}, Amazon: &a}
	if r, _ := p.Identify(context.Background(), "9780747594147", nil); r.Candidates[0].Amazon != page+"0747594147" {
		t.Errorf("%+v", r)
	}
}
