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
	Second                              string   // the largest text that is not the title
	Words                               []string // every other useful word, for a loose search
	All                                 string   // everything printed on it except the series line, for when the layout misleads
}

var (
	// Praise and marketing. Reviewers are names too, so these go before looking for the author.
	blurb = regexp.MustCompile(`(?i)["“”]|best-?\s?sell(?:er|ing)|author of|\bpraise\b|\bwinner of\b`)
	// "A Novel" often shares a block with the title, so only the words go.
	aNovel = regexp.MustCompile(`(?i)[\s:]*\ba novel\b`)
	// "— George R. R. Martin": a dash, then a name to the end.
	credit     = regexp.MustCompile(`(?:^\s*[—–-]|\s[—–])\s*\p{Lu}[\p{L}.'’]*(?:\s+\p{Lu}[\p{L}.'’]*)*\s*$`)
	seriesLine = regexp.MustCompile(`(?i)^book\s+(\w+)\s+(?:of|in)\s+(?:the\s+)?(.+?)(?:\s+(?:trilogy|series|saga|cycle|quartet))?$`)
	digits     = regexp.MustCompile(`^\d+$`)
	numbers    = map[string]string{"one": "1", "two": "2", "three": "3", "four": "4", "five": "5", "six": "6",
		"seven": "7", "eight": "8", "nine": "9", "ten": "10", "eleven": "11", "twelve": "12",
		"i": "1", "ii": "2", "iii": "3", "iv": "4", "v": "5", "vi": "6", "vii": "7", "viii": "8", "ix": "9", "x": "10", "xi": "11", "xii": "12"}
	backText    = regexp.MustCompile(`(?i)\bisbn\b|\balso by\b`)
	seriesStart = regexp.MustCompile(`(?i)^book\s+\w+\s+(?:of|in)\b`)
)

// looksBack: this is the back of a book. Fronts have far fewer words, even with praise on them.
func looksBack(blocks []Block) bool {
	words := 0
	for _, b := range blocks {
		words += len(strings.Fields(b.Text))
		if backText.MatchString(b.Text) {
			return true
		}
	}
	return words > 60
}

// ReadCover takes the largest text as the title and the largest name-like text left over as the author.
func ReadCover(blocks []Block) Guess {
	var g Guess
	var rest []Block
	for _, b := range joinSeries(blocks) {
		// Text readers disagree on apostrophes; book databases mostly use the straight one.
		b.Text = strings.ReplaceAll(strings.Join(strings.Fields(b.Text), " "), "’", "'")
		b.Text = strings.TrimSpace(aNovel.ReplaceAllString(b.Text, ""))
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
				g.Series, g.SeriesNumber = calmCase(m[2]), n
				continue
			}
		}
		rest = append(rest, b)
		g.All += " " + b.Text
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

	var author, second Block
	for i, b := range rest {
		if i >= from && i < to {
			continue
		}
		if b.Height > second.Height {
			second = b
		}
		if looksLikeName(b.Text) && b.Height > author.Height {
			author = b
		}
	}
	g.Author, g.Second = author.Text, second.Text
	return g
}

// joinSeries puts a series line that was printed over several lines back together: BOOK I OF THE / RED RISING / SERIES.
func joinSeries(blocks []Block) []Block {
	bs := slices.Clone(blocks)
	slices.SortStableFunc(bs, func(a, b Block) int { return cmp.Compare(a.Top, b.Top) })
	for i := range bs {
		if !seriesStart.MatchString(strings.TrimSpace(bs[i].Text)) {
			continue
		}
		end := i + 1
		for end < len(bs) && end < i+3 && bs[end].Top-(bs[end-1].Top+bs[end-1].Height) < bs[i].Height && !blurb.MatchString(bs[end].Text) {
			end++
		}
		// Only when it makes sense of the line: a complete line keeps its neighbours out.
		if complete := regexp.MustCompile(`(?i)(trilogy|series|saga|cycle|quartet)\s*$`); !complete.MatchString(bs[i].Text) {
			for ; end > i+1; end-- {
				if complete.MatchString(bs[end-1].Text) {
					for _, b := range bs[i+1 : end] {
						bs[i].Text += " " + b.Text
					}
					return slices.Delete(bs, i+1, end)
				}
			}
		}
		return bs
	}
	return bs
}

// readings is the guess, plus the other way round when the biggest text could be a famous author's name.
func (g Guess) readings() []Guess {
	rs := []Guess{g}
	if !looksLikeName(g.Title) {
		return rs
	}
	// A first book often has its series' name, and its title can be unreadable where the series line is not.
	for i, title := range []string{g.Second, g.Series} {
		if title != "" && (i == 0 || g.Author == "") {
			r := g
			r.Title, r.Author = title, g.Title
			rs = append(rs, r)
		}
	}
	return rs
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

// Small words inside names: Antoine de Saint-Exupery, Ursula K. Le Guin.
var particles = []string{"de", "da", "di", "du", "del", "della", "van", "von", "der", "den", "la", "le", "bin", "al"}

// looksLikeName: two to four words, each starting with a capital.
func looksLikeName(s string) bool {
	words := strings.Fields(s)
	if len(words) < 2 || len(words) > 4 {
		return false
	}
	for i, w := range words {
		if !unicode.IsUpper([]rune(w)[0]) && (i == 0 || !slices.Contains(particles, w)) {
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

// calmCase turns a line printed in capitals into a normal title: THE LORD OF THE RINGS, The Lord of the Rings.
func calmCase(s string) string {
	if s != strings.ToUpper(s) {
		return s
	}
	words := strings.Fields(strings.ToLower(s))
	for i, w := range words {
		if i == 0 || !slices.Contains([]string{"a", "an", "and", "in", "of", "on", "the", "to"}, w) {
			r := []rune(w)
			r[0] = unicode.ToUpper(r[0])
			words[i] = string(r)
		}
	}
	return strings.Join(words, " ")
}
