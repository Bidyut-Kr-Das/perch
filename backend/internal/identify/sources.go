package identify

import (
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"
)

// Candidate is a book the cover might belong to. BookID is set once the book is in our own database.
type Candidate struct {
	BookID        int64    `json:"bookId,omitempty"`
	Title         string   `json:"title"`
	Subtitle      string   `json:"subtitle,omitempty"`
	Authors       []string `json:"authors"`
	Description   string   `json:"description,omitempty"`
	Published     string   `json:"published,omitempty"` // YYYY, YYYY-MM or YYYY-MM-DD
	Pages         int      `json:"pages,omitempty"`
	Genres        []string `json:"genres"`
	Rating        float64  `json:"rating,omitempty"`
	CoverURL      string   `json:"coverUrl,omitempty"`
	Amazon        string   `json:"amazon,omitempty"` // where to buy it; only looked up for the best match
	ISBNs         []string `json:"-"`                // ISBN-13, every known edition: thousands for a classic, so never sent to phones
	GoogleBooksID string   `json:"-"`
	OpenLibraryID string   `json:"-"`
}

// Query: ISBN wins, then Title (with Author if known), then loose Text.
type Query struct{ ISBN, Title, Author, Text string }

// Source is an outside book database.
type Source interface {
	Search(ctx context.Context, q Query) ([]Candidate, error)
}

// Zero values of BaseURL mean the real service; tests point them at a local server.
type GoogleBooks struct{ BaseURL, Key string }
type OpenLibrary struct{ BaseURL string }

const maxGenres = 5

func (g GoogleBooks) Search(ctx context.Context, q Query) ([]Candidate, error) {
	v := url.Values{"maxResults": {"10"}, "printType": {"books"}}
	if q.ISBN == "" { // a number means one exact edition, whatever its language
		v.Set("langRestrict", "en")
	}
	switch {
	case q.ISBN != "":
		v.Set("q", "isbn:"+q.ISBN)
	case q.Title != "":
		s := `intitle:"` + unquote(q.Title) + `"`
		if q.Author != "" {
			s += ` inauthor:"` + unquote(q.Author) + `"`
		}
		v.Set("q", s)
	default:
		v.Set("q", q.Text)
	}
	if g.Key != "" {
		v.Set("key", g.Key)
	}
	var out struct {
		Items []struct {
			ID         string
			VolumeInfo struct {
				Title, Subtitle, Description, PublishedDate string
				Authors, Categories                         []string
				IndustryIdentifiers                         []struct{ Identifier string }
				PageCount                                   int
				AverageRating                               float64
				ImageLinks                                  struct{ Thumbnail string }
			}
		}
	}
	address := cmp.Or(g.BaseURL, "https://www.googleapis.com/books/v1") + "/volumes"
	if err := getJSON(ctx, address, v, &out); err != nil {
		return nil, fmt.Errorf("google books: %w", err)
	}
	if len(out.Items) == 0 && v.Has("langRestrict") { // not an English book
		v.Del("langRestrict")
		if err := getJSON(ctx, address, v, &out); err != nil {
			return nil, fmt.Errorf("google books: %w", err)
		}
	}
	var cs []Candidate
	for _, it := range out.Items {
		b := it.VolumeInfo
		var isbns []string
		for _, id := range b.IndustryIdentifiers {
			isbns = append(isbns, id.Identifier)
		}
		cs = append(cs, Candidate{
			Title: b.Title, Subtitle: b.Subtitle, Authors: list(b.Authors), Description: b.Description, Published: b.PublishedDate,
			Pages: b.PageCount, Genres: list(b.Categories), Rating: b.AverageRating, ISBNs: cleanISBNs(isbns), GoogleBooksID: it.ID,
			CoverURL: googleCover(b.ImageLinks.Thumbnail),
		})
	}
	return cs, nil
}

// googleCover asks for up to 800 pixels across; the plain link is a 128 pixel thumbnail, sometimes with a drawn page curl.
func googleCover(link string) string {
	if link == "" {
		return ""
	}
	return strings.Replace(strings.Replace(link, "http://", "https://", 1), "&edge=curl", "", 1) + "&fife=w800"
}

func (o OpenLibrary) Search(ctx context.Context, q Query) ([]Candidate, error) {
	// Without "fields" the answer leaves out the ISBNs.
	v := url.Values{"limit": {"10"}, "fields": {"key,title,subtitle,author_name,isbn,number_of_pages_median,first_publish_year,cover_i,subject,ratings_average"}}
	switch {
	case q.ISBN != "":
		v.Set("isbn", q.ISBN)
	case q.Title != "":
		v.Set("title", q.Title)
		if q.Author != "" {
			v.Set("author", q.Author)
		}
	default:
		v.Set("q", q.Text)
	}
	var out struct {
		Docs []struct {
			Key, Title, Subtitle string
			AuthorName           []string `json:"author_name"`
			ISBN, Subject        []string
			Pages                int     `json:"number_of_pages_median"`
			Year                 int     `json:"first_publish_year"`
			Cover                int     `json:"cover_i"`
			Rating               float64 `json:"ratings_average"`
		}
	}
	if err := getJSON(ctx, cmp.Or(o.BaseURL, "https://openlibrary.org")+"/search.json", v, &out); err != nil {
		return nil, fmt.Errorf("open library: %w", err)
	}
	var cs []Candidate
	for _, d := range out.Docs {
		c := Candidate{
			Title: d.Title, Subtitle: d.Subtitle, Authors: list(d.AuthorName), Pages: d.Pages,
			Genres: list(d.Subject), Rating: d.Rating, ISBNs: cleanISBNs(d.ISBN), OpenLibraryID: d.Key,
		}
		if d.Year > 0 {
			c.Published = strconv.Itoa(d.Year)
		}
		if d.Cover > 0 {
			c.CoverURL = openLibraryCover(d.Cover)
		}
		if len(c.Genres) > maxGenres {
			c.Genres = c.Genres[:maxGenres]
		}
		cs = append(cs, c)
	}
	return cs, nil
}

func openLibraryCover(id int) string {
	return fmt.Sprintf("https://covers.openlibrary.org/b/id/%d-L.jpg", id)
}

var client = &http.Client{Timeout: 4 * time.Second}

func getJSON(ctx context.Context, address string, v url.Values, out any) error {
	r, err := http.NewRequestWithContext(ctx, http.MethodGet, address+"?"+v.Encode(), nil)
	if err != nil {
		return err
	}
	r.Header.Set("User-Agent", "Perch")
	res, err := client.Do(r)
	if err != nil {
		// The url.Error text holds the full address, and with it the API key. Keep only the cause.
		var ue *url.Error
		if errors.As(err, &ue) {
			return ue.Err
		}
		return err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("status %d", res.StatusCode)
	}
	return json.NewDecoder(io.LimitReader(res.Body, 8<<20)).Decode(out)
}

func cleanISBNs(in []string) []string {
	out := []string{}
	for _, s := range in {
		if n, ok := NormalizeISBN(s); ok && !slices.Contains(out, n) {
			out = append(out, n)
		}
	}
	return out
}

// list keeps JSON answers as [] rather than null.
func list(s []string) []string {
	if s == nil {
		return []string{}
	}
	return s
}

func unquote(s string) string { return strings.ReplaceAll(s, `"`, "") }
