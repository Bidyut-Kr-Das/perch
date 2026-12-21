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
	author := 0.0
	for _, a := range c.Authors {
		author = max(author, similar(a, g.Author))
	}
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
	return 0.6*similar(c.Title, g.Title) + 0.3*author + 0.1*words
}

// Top returns the n best, without the same book twice.
func Top(cs []Candidate, g Guess, n int) []Candidate {
	sorted := slices.Clone(cs)
	slices.SortStableFunc(sorted, func(a, b Candidate) int { return cmp.Compare(Score(b, g), Score(a, g)) })
	out := []Candidate{}
	for _, c := range sorted {
		if len(out) == n {
			break
		}
		if !slices.ContainsFunc(out, func(o Candidate) bool { return sameBook(o, c) }) {
			out = append(out, c)
		}
	}
	return out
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

// similar compares letter pairs (Dice), which forgives a few misread letters. Empty text is never similar.
func similar(a, b string) float64 {
	x, y := pairs(a), pairs(b)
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

func pairs(s string) map[string]int {
	r := []rune(strings.Map(func(r rune) rune {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			return unicode.ToLower(r)
		}
		return -1
	}, s))
	m := map[string]int{}
	for i := 0; i+1 < len(r); i++ {
		m[string(r[i:i+2])]++
	}
	return m
}
