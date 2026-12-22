package identify

import (
	"cmp"
	"slices"
	"strings"
	"unicode"
)

// A loose text search returns plenty of strangers; below this a candidate is not worth showing.
const goodScore = 0.45

// Score says how well a book fits the cover, 0 to 1: title first, then author, then stray words.
func Score(c Candidate, g Guess) float64 {
	author := c.byAuthor(g.Author)
	words := 0.0
	if len(g.Words) > 0 {
		all := strings.ToLower(c.Title + " " + c.Subtitle + " " + strings.Join(c.Authors, " "))
		for _, w := range g.Words {
			if strings.Contains(all, w) {
				words++
			}
		}
		words /= float64(len(g.Words))
	}
	return max(0.6*similar(c.Title, g.Title)+0.3*author+0.1*words, printed(c, g.All, words))
}

// byAuthor says how close the closest of the book's authors comes to name.
func (c Candidate) byAuthor(name string) float64 {
	s := 0.0
	for _, a := range c.Authors {
		s = max(s, similar(a, name))
	}
	return s
}

// printed scores a book by how much of its title and author is anywhere on the cover: with lines of very different
// sizes the layout names the wrong title. It is worth less than a title in its place, which may be the series' name.
func printed(c Candidate, all string, words float64) float64 {
	author := 0.0
	for _, a := range c.Authors {
		author = max(author, contained(a, all))
	}
	if author < 0.5 {
		return 0
	}
	return 0.8 * (0.6*contained(c.Title, all) + 0.3*author + 0.1*words)
}

// contained is the share of s's letter triples that are in all. Triples forgive misread letters and broken words.
func contained(s, all string) float64 {
	x, y := grams(s, 3), grams(all, 3)
	total, shared := 0, 0
	for p, n := range x {
		total += n
		if y[p] > 0 {
			shared += n
		}
	}
	if total == 0 {
		return 0
	}
	return float64(shared) / float64(total)
}

// best is the score under the reading that fits the book most.
func best(c Candidate, readings []Guess) float64 {
	s := 0.0
	for _, g := range readings {
		s = max(s, Score(c, g))
	}
	return s
}

// top returns the n best, without the same book twice.
func top(cs []Candidate, readings []Guess, n int) []Candidate {
	sorted := slices.Clone(cs)
	slices.SortStableFunc(sorted, func(a, b Candidate) int {
		// Equally good: the one with a picture.
		return cmp.Or(cmp.Compare(best(b, readings), best(a, readings)), cmp.Compare(min(1, len(b.CoverURL)), min(1, len(a.CoverURL))))
	})
	out := []Candidate{}
	for _, c := range sorted {
		if i := slices.IndexFunc(out, func(o Candidate) bool { return sameBook(o, c) }); i < 0 {
			out = append(out, c)
		} else if out[i].BookID == 0 {
			out[i].fill(c)
		}
	}
	return out[:min(n, len(out))]
}

func sameBook(a, b Candidate) bool {
	if slices.ContainsFunc(a.ISBNs, func(s string) bool { return slices.Contains(b.ISBNs, s) }) {
		return true
	}
	return strings.EqualFold(a.Title, b.Title) && strings.EqualFold(firstOf(a.Authors), firstOf(b.Authors))
}

func firstOf(s []string) string {
	if len(s) == 0 {
		return ""
	}
	return s[0]
}

// SameTitle is loose enough for subtitles and spelling, and strict enough to catch an ISBN filed under the wrong book.
func SameTitle(a, b string) bool { return strings.EqualFold(a, b) || similar(a, b) >= 0.5 }

// fill takes what c is missing from another record of the same book.
func (c *Candidate) fill(o Candidate) {
	c.CoverURL = cmp.Or(c.CoverURL, o.CoverURL)
	c.Description = cmp.Or(c.Description, o.Description)
	c.Published = cmp.Or(c.Published, o.Published)
	c.Pages = cmp.Or(c.Pages, o.Pages)
	c.GoogleBooksID = cmp.Or(c.GoogleBooksID, o.GoogleBooksID)
	c.OpenLibraryID = cmp.Or(c.OpenLibraryID, o.OpenLibraryID)
	for _, n := range o.ISBNs {
		if !slices.Contains(c.ISBNs, n) {
			c.ISBNs = append(c.ISBNs, n)
		}
	}
}

// similar compares letter pairs (Dice), which forgives a few misread letters. Empty text is never similar.
func similar(a, b string) float64 {
	x, y := grams(a, 2), grams(b, 2)
	total := 0
	shared := 0
	for p, n := range x {
		total += n
		shared += min(n, y[p])
	}
	for _, n := range y {
		total += n
	}
	if total == 0 {
		return 0
	}
	return 2 * float64(shared) / float64(total)
}

// grams counts the runs of n letters or digits in s, ignoring case, spaces and signs.
func grams(s string, n int) map[string]int {
	r := []rune(strings.Map(func(r rune) rune {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			return unicode.ToLower(r)
		}
		return -1
	}, s))
	m := map[string]int{}
	for i := 0; i+n <= len(r); i++ {
		m[string(r[i:i+n])]++
	}
	return m
}
