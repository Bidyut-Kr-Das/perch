package identify

import (
	"cmp"
	"context"
	"log"
	"net/url"
	"slices"
	"strings"
)

// AppleBooks is only asked for covers: its search is free, needs no key, and has the sharpest pictures.
// The UK store, because the editions sold in India are mostly the British ones.
type AppleBooks struct{ BaseURL string }

// Sharpen gives the new books among cs a better cover where Apple has the same book. One search serves them all.
// It is a bonus: when it fails, the covers stay as they are.
func (a AppleBooks) Sharpen(ctx context.Context, cs []Candidate) {
	i := slices.IndexFunc(cs, func(c Candidate) bool { return c.BookID == 0 && len(c.Authors) > 0 })
	if i < 0 {
		return
	}
	v := url.Values{"media": {"ebook"}, "country": {"gb"}, "limit": {"15"},
		"term": {editionNoise.ReplaceAllString(cs[i].Title, "") + " " + cs[i].Authors[0]}}
	var out struct {
		Results []struct{ TrackName, ArtistName, ArtworkUrl100 string }
	}
	if err := getJSON(ctx, cmp.Or(a.BaseURL, "https://itunes.apple.com")+"/search", v, &out); err != nil {
		log.Print("apple books: ", err)
		return
	}
	for i := range cs {
		c := &cs[i]
		if c.BookID != 0 || len(c.Authors) == 0 {
			continue
		}
		for _, r := range out.Results {
			// The same title, not merely a similar one: an omnibus or a sequel has another cover.
			if strings.HasSuffix(r.ArtworkUrl100, "/100x100bb.jpg") && plainTitle(r.TrackName) == plainTitle(c.Title) && similar(r.ArtistName, c.Authors[0]) > 0.7 {
				c.CoverURL = strings.TrimSuffix(r.ArtworkUrl100, "100x100bb.jpg") + "600x900bb.jpg"
				break
			}
		}
	}
}

func plainTitle(s string) string {
	return strings.ToLower(strings.TrimSpace(strings.ReplaceAll(editionNoise.ReplaceAllString(s, ""), "’", "'")))
}
