package identify

import (
	"cmp"
	"context"
	"net/http"
	"slices"
	"strings"
	"sync"
)

// Amazon finds the page of one exact edition: there, a printed book's id is its ISBN-10.
type Amazon struct{ BaseURL string }

const amazonIndia = "https://www.amazon.in"

// Link prefers the scanned edition, then any other that is sold. Empty when none is known to be.
func (a Amazon) Link(ctx context.Context, scanned string, isbns []string) string {
	// Amazon sometimes refuses to answer a server. The number off the book itself is good enough then.
	if id := isbn10(scanned); id != "" && a.status(ctx, id) != http.StatusNotFound {
		return amazonIndia + "/dp/" + id
	}
	ids := editions(slices.DeleteFunc(slices.Clone(isbns), func(n string) bool { return n == scanned }), 8)
	sold := make([]bool, len(ids))
	var wg sync.WaitGroup
	for i, id := range ids {
		wg.Go(func() { sold[i] = a.status(ctx, id) == http.StatusOK })
	}
	wg.Wait()
	if i := slices.Index(sold, true); i >= 0 {
		return amazonIndia + "/dp/" + ids[i]
	}
	return ""
}

// editions are the ids of at most limit editions: those printed in India, then those in English.
func editions(isbns []string, limit int) (ids []string) {
	for _, group := range [][]string{{"97881", "97893"}, {"9780", "9781"}} {
		for _, n := range isbns {
			if len(ids) < limit && slices.ContainsFunc(group, func(p string) bool { return strings.HasPrefix(n, p) }) {
				ids = append(ids, isbn10(n))
			}
		}
	}
	return ids
}

// covers are not checked: an edition without a picture answers with a single pixel, which the phone leaves out.
func (a Amazon) covers(isbns []string) (urls []string) {
	for _, id := range editions(isbns, 20) {
		urls = append(urls, "https://m.media-amazon.com/images/P/"+id+".01._SCLZZZZZZZ_.jpg")
	}
	return urls
}

// status is 0 without an answer. Only the answer's first line matters, so the page itself is not read.
func (a Amazon) status(ctx context.Context, id string) int {
	r, err := http.NewRequestWithContext(ctx, http.MethodGet, cmp.Or(a.BaseURL, amazonIndia)+"/dp/"+id, nil)
	if err != nil {
		return 0
	}
	r.Header.Set("User-Agent", "Perch")
	res, err := client.Do(r)
	if err != nil {
		return 0
	}
	res.Body.Close()
	return res.StatusCode
}

// isbn10 is empty for the numbers that have no short form.
func isbn10(isbn13 string) string {
	if len(isbn13) != 13 || !strings.HasPrefix(isbn13, "978") {
		return ""
	}
	s := isbn13[3:12]
	sum := 0
	for i, r := range s {
		sum += int(r-'0') * (10 - i)
	}
	return s + string("0123456789X"[(11-sum%11)%11])
}
