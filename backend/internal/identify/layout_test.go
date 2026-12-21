package identify

import (
	"slices"
	"testing"
)

var assassinsQuest = []Block{
	{Text: "ROBIN HOBB", Top: .08, Height: .07},
	{Text: "Assassin's Quest", Top: .30, Height: .11},
	{Text: "Book Three of the Farseer Trilogy", Top: .45, Height: .035},
	{Text: `"Fantasy as it ought to be written" — George R. R. Martin`, Top: .85, Height: .025},
}

func TestReadCoverAssassinsQuest(t *testing.T) {
	g := ReadCover(assassinsQuest)
	if g.Title != "Assassin's Quest" || g.Author != "ROBIN HOBB" || g.Series != "Farseer" || g.SeriesNumber != "3" {
		t.Fatalf("%+v", g)
	}
	if !slices.Contains(g.Words, "farseer") || slices.Contains(g.Words, "martin") {
		t.Fatalf("words: %v", g.Words)
	}
}

func TestReadCoverSeriesInCapitals(t *testing.T) {
	for line, want := range map[string]string{
		"BOOK THREE OF THE FARSEER TRILOGY": "Farseer",
		"BOOK 1 OF THE LORD OF THE RINGS":   "Lord of the Rings",
		"Book Two of the MaddAddam Trilogy": "MaddAddam",
	} {
		if g := ReadCover([]Block{{Text: "T", Height: .2}, {Text: line, Top: .5, Height: .03}}); g.Series != want {
			t.Errorf("%s: %q", line, g.Series)
		}
	}
}

func TestReadCover(t *testing.T) {
	for name, c := range map[string]struct {
		blocks        []Block
		title, author string
	}{
		"title only": {[]Block{{Text: "Educated", Height: .2}}, "Educated", ""},
		"title over two lines": {[]Block{
			{Text: "The Night", Top: .20, Height: .10},
			{Text: "Circus", Top: .31, Height: .10},
			{Text: "Erin Morgenstern", Top: .80, Height: .05},
		}, "The Night Circus", "Erin Morgenstern"},
		"author as big as the title, right below it": {[]Block{
			{Text: "EDUCATED", Top: .20, Height: .10},
			{Text: "TARA WESTOVER", Top: .31, Height: .10},
			{Text: "The Sunday Times bestselling memoir", Top: .70, Height: .03},
		}, "EDUCATED", "TARA WESTOVER"},
		"reviewer on their own line": {[]Block{
			{Text: "Circe", Top: .3, Height: .2},
			{Text: "— Ann Patchett", Top: .7, Height: .04},
			{Text: "Madeline Miller", Top: .8, Height: .03},
		}, "Circe", "Madeline Miller"},
		"curly apostrophe":                  {[]Block{{Text: "Assassin’s  Quest", Height: .2}}, "Assassin's Quest", ""},
		"a novel, in the title's own block": {[]Block{{Text: "THE MARTIAN A NOVEL", Height: .2}}, "THE MARTIAN", ""},
		"winner is a title too":             {[]Block{{Text: "The Winner", Height: .2}}, "The Winner", ""},
		"bestseller is not an author": {[]Block{
			{Text: "NEW YORK TIMES BESTSELLER", Top: .05, Height: .05},
			{Text: "Circe", Top: .3, Height: .2},
			{Text: "Madeline Miller", Top: .8, Height: .04},
		}, "Circe", "Madeline Miller"},
		"small words inside a name": {[]Block{
			{Text: "Wind", Top: .3, Height: .2},
			{Text: "Antoine de Saint-Exupery", Top: .8, Height: .04},
		}, "Wind", "Antoine de Saint-Exupery"},
		"nothing readable": {nil, "", ""},
	} {
		if g := ReadCover(c.blocks); g.Title != c.title || g.Author != c.author {
			t.Errorf("%s: title %q, author %q", name, g.Title, g.Author)
		}
	}
}

// The real cover: the title runs up the side and is not read at all.
var redRising = []Block{
	{Text: "#1 NEW YORK TIMES BESTSELLING AUTHOR", Top: .03, Height: .02},
	{Text: "PIERCE", Top: .07, Height: .07},
	{Text: "BROWN", Top: .155, Height: .07},
	{Text: "BOOK I OF THE", Top: .88, Height: .02},
	{Text: "RED RISING", Top: .905, Height: .028},
	{Text: "SERIES", Top: .945, Height: .018},
}

func TestReadCoverRomanSeriesOverThreeLines(t *testing.T) {
	g := ReadCover(redRising)
	if g.Series != "Red Rising" || g.SeriesNumber != "1" || g.Title != "PIERCE BROWN" {
		t.Fatalf("%+v", g)
	}
}
