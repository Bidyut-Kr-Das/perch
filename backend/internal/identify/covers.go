package identify

import (
	"cmp"
	"context"
	"log"
	"net/url"
	"slices"
	"strings"
	"sync"
	"time"
)

// AppleBooks is only asked for covers: its search is free, needs no key, and has the sharpest pictures.
// The UK store, because the editions sold in India are mostly the British ones.
type AppleBooks struct{ BaseURL string }

type appleBook struct{ TrackName, ArtistName, ArtworkUrl100 string }

func (a AppleBooks) search(ctx context.Context, c Candidate) ([]appleBook, error) {
	v := url.Values{"media": {"ebook"}, "country": {"gb"}, "limit": {"15"},
		"term": {editionNoise.ReplaceAllString(c.Title, "") + " " + firstOf(c.Authors)}}
	var out struct{ Results []appleBook }
	err := getJSON(ctx, cmp.Or(a.BaseURL, "https://itunes.apple.com")+"/search", v, &out)
	return out.Results, err
}

// cover is empty unless it is the same title, not merely a similar one: an omnibus or a sequel has another cover.
func (r appleBook) cover(c Candidate) string {
	art, ok := strings.CutSuffix(r.ArtworkUrl100, "/100x100bb.jpg")
	if !ok || plainTitle(r.TrackName) != plainTitle(c.Title) || similar(r.ArtistName, firstOf(c.Authors)) <= 0.7 {
		return ""
	}
	return art + "/600x900bb.jpg"
}

// OtherCovers is every cover the book databases have for c, its own first. A database that fails has none.
func (p *Pipeline) OtherCovers(ctx context.Context, c Candidate) []string {
	ctx, cancel := context.WithTimeout(ctx, 6*time.Second)
	defer cancel()
	author := firstOf(c.Authors)
	jobs := []func() ([]string, error){}
	if p.Covers != nil {
		jobs = append(jobs, func() (urls []string, err error) {
			found, err := p.Covers.search(ctx, c)
			for _, r := range found {
				urls = append(urls, r.cover(c))
			}
			return urls, err
		})
	}
	if p.Amazon != nil { // before Open Library, whose many editions would fill the list
		jobs = append(jobs, func() ([]string, error) { return p.Amazon.covers(c.ISBNs), nil })
	}
	for _, s := range p.Sources {
		if o, ok := s.(OpenLibrary); ok && c.OpenLibraryID != "" {
			jobs = append(jobs, func() ([]string, error) { return o.editionCovers(ctx, c.OpenLibraryID) })
		}
		jobs = append(jobs, func() (urls []string, err error) {
			found, err := s.Search(ctx, Query{Title: editionNoise.ReplaceAllString(c.Title, ""), Author: author})
			for _, f := range found {
				// Loose, because the reader looks at them: "Septimus Heap, Book Four: Queste" is Queste.
				same := SameTitle(f.Title, c.Title) || strings.Contains(strings.ToLower(f.Title), plainTitle(c.Title))
				if same && (author == "" || f.byAuthor(author) >= 0.5) {
					urls = append(urls, f.CoverURL)
				}
			}
			return urls, err
		})
	}
	answers := make([][]string, len(jobs))
	var wg sync.WaitGroup
	for i, job := range jobs {
		wg.Go(func() {
			var err error
			if answers[i], err = job(); err != nil {
				log.Print("covers: ", err)
			}
		})
	}
	wg.Wait()
	all := []string{}
	for _, u := range slices.Concat([]string{c.CoverURL}, slices.Concat(answers...)) {
		if u != "" && !slices.Contains(all, u) {
			all = append(all, u)
		}
	}
	return all[:min(len(all), 30)]
}

// editionCovers leaves out the editions that are known to be in another language.
func (o OpenLibrary) editionCovers(ctx context.Context, work string) (urls []string, err error) {
	var out struct {
		Entries []struct {
			Covers    []int
			Languages []struct{ Key string }
		}
	}
	err = getJSON(ctx, cmp.Or(o.BaseURL, "https://openlibrary.org")+work+"/editions.json", url.Values{"limit": {"100"}}, &out)
	for _, e := range out.Entries {
		if len(e.Covers) > 0 && e.Covers[0] > 0 && (len(e.Languages) == 0 || e.Languages[0].Key == "/languages/eng") {
			urls = append(urls, openLibraryCover(e.Covers[0]))
		}
	}
	return urls, err
}

// KnownCover: a cover from one of the book databases or Amazon, and from nowhere else on the internet.
func KnownCover(address string) bool {
	u, err := url.Parse(address)
	return err == nil && u.Scheme == "https" && len(address) <= 1000 &&
		(u.Host == "books.google.com" || u.Host == "covers.openlibrary.org" || u.Host == "m.media-amazon.com" || strings.HasSuffix(u.Host, ".mzstatic.com"))
}

// Sharpen gives the new books among cs a better cover where Apple has the same book. One search serves them all.
// It is a bonus: when it fails, the covers stay as they are.
func (a AppleBooks) Sharpen(ctx context.Context, cs []Candidate) {
	i := slices.IndexFunc(cs, func(c Candidate) bool { return c.BookID == 0 && len(c.Authors) > 0 })
	if i < 0 {
		return
	}
	found, err := a.search(ctx, cs[i])
	if err != nil {
		log.Print("apple books: ", err)
		return
	}
	for i := range cs {
		c := &cs[i]
		if c.BookID != 0 || len(c.Authors) == 0 {
			continue
		}
		for _, r := range found {
			if u := r.cover(*c); u != "" {
				c.CoverURL = u
				break
			}
		}
	}
}

func plainTitle(s string) string {
	return strings.ToLower(strings.TrimSpace(strings.ReplaceAll(editionNoise.ReplaceAllString(s, ""), "’", "'")))
}
