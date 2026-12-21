// Package identify works out which book a photographed cover belongs to, cheapest way first.
package identify

import (
	"cmp"
	"regexp"
	"slices"
	"strings"
	"unicode"
)

// Block is one piece of text on the cover. Positions are fractions of the image, 0 to 1.
type Block struct {
	Text   string  `json:"text"`
	Top    float64 `json:"top"`
	Left   float64 `json:"left"`
	Height float64 `json:"height"`
}

// Guess is what the cover seems to say.
type Guess struct {
	Title, Author, Series, SeriesNumber string
	Words                               []string // every other useful word, for a loose search
}

var (
	// Praise and marketing. Reviewers are names too, so these go before looking for the author.
	blurb = regexp.MustCompile(`(?i)["“”]|bestselling|best-selling|author of|\ba novel\b|\bpraise\b|\bwinner\b`)
	// "— George R. R. Martin": a dash, then a name to the end.
	credit     = regexp.MustCompile(`(?:^\s*[—–-]|\s[—–])\s*\p{Lu}[\p{L}.'’]*(?:\s+\p{Lu}[\p{L}.'’]*)*\s*$`)
	seriesLine = regexp.MustCompile(`(?i)^book\s+(\w+)\s+of\s+(?:the\s+)?(.+?)(?:\s+(?:trilogy|series|saga|cycle|quartet))?$`)
	digits     = regexp.MustCompile(`^\d+$`)
	numbers    = map[string]string{"one": "1", "two": "2", "three": "3", "four": "4", "five": "5", "six": "6",
		"seven": "7", "eight": "8", "nine": "9", "ten": "10", "eleven": "11", "twelve": "12"}
)

// ReadCover takes the largest text as the title and the largest name-like text left over as the author.
func ReadCover(blocks []Block) Guess {
	var g Guess
	var rest []Block
	for _, b := range blocks {
		// Text readers disagree on apostrophes; book databases mostly use the straight one.
		b.Text = strings.ReplaceAll(strings.Join(strings.Fields(b.Text), " "), "’", "'")
		if b.Text == "" || blurb.MatchString(b.Text) || credit.MatchString(b.Text) {
			continue
		}
		g.addWords(b.Text)
		if m := seriesLine.FindStringSubmatch(b.Text); m != nil {
			n := numbers[strings.ToLower(m[1])]
			if digits.MatchString(m[1]) {
				n = m[1]
			}
			if n != "" {
				g.Series, g.SeriesNumber = m[2], n
				continue
			}
		}
		rest = append(rest, b)
	}
	if len(rest) == 0 {
		return g
	}
	slices.SortStableFunc(rest, func(a, b Block) int { return cmp.Compare(a.Top, b.Top) })
	big := 0
	for i, b := range rest {
		if b.Height > rest[big].Height {
			big = i
		}
	}
	// A long title runs over several lines of the same size.
	from, to := big, big+1
	for from > 0 && sameLine(rest[from-1], rest[from], rest[big]) && !lastName(rest, from-1, from, to) {
		from--
	}
	for to < len(rest) && sameLine(rest[to-1], rest[to], rest[big]) && !lastName(rest, to, from, to) {
		to++
	}
	var title []string
	for _, b := range rest[from:to] {
		title = append(title, b.Text)
	}
	g.Title = strings.Join(title, " ")

	var author Block
	for i, b := range rest {
		if (i < from || i >= to) && looksLikeName(b.Text) && b.Height > author.Height {
			author = b
		}
	}
	g.Author = author.Text
	return g
}

// sameLine: b follows a closely, and the two are about as tall as the title's biggest line.
func sameLine(a, b, big Block) bool {
	return min(a.Height, b.Height) >= big.Height*0.9 && b.Top-(a.Top+a.Height) < big.Height
}

// lastName: line i is the only thing outside the title that could be the author, so it is not a title line.
func lastName(rest []Block, i, from, to int) bool {
	if !looksLikeName(rest[i].Text) {
		return false
	}
	for j, b := range rest {
		if j != i && (j < from || j >= to) && looksLikeName(b.Text) {
			return false
		}
	}
	return true
}

// looksLikeName: two to four words, each starting with a capital.
func looksLikeName(s string) bool {
	words := strings.Fields(s)
	if len(words) < 2 || len(words) > 4 {
		return false
	}
	for _, w := range words {
		if !unicode.IsUpper([]rune(w)[0]) {
			return false
		}
	}
	return true
}

func (g *Guess) addWords(s string) {
	for _, w := range strings.FieldsFunc(strings.ToLower(s), func(r rune) bool { return !unicode.IsLetter(r) && !unicode.IsDigit(r) }) {
		if len(g.Words) < 40 && len([]rune(w)) >= 3 && !slices.Contains(g.Words, w) {
			g.Words = append(g.Words, w)
		}
	}
}
