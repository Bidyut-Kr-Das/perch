package identify

import "testing"

func TestScoreRanksTheRightBook(t *testing.T) {
	g := ReadCover(assassinsQuest)
	right := Candidate{Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}}
	wrong := Candidate{Title: "Assassin's Creed: Renaissance", Authors: []string{"Oliver Bowden"}}
	if s := Score(right, g); s < goodScore || s > 1 {
		t.Errorf("right book: %v", s)
	}
	if s := Score(wrong, g); s >= goodScore {
		t.Errorf("wrong book: %v", s)
	}
	got := top([]Candidate{wrong, right}, []Guess{g}, 5)
	if len(got) != 2 || got[0].Title != right.Title {
		t.Errorf("order: %+v", got)
	}
}

func TestTopDeduplicates(t *testing.T) {
	g := Guess{Title: "Circe"}
	got := top([]Candidate{
		{Title: "Circe", Authors: []string{"Madeline Miller"}, ISBNs: []string{"1", "2"}},
		{Title: "CIRCE (large print)", Authors: []string{"M. Miller"}, ISBNs: []string{"2"}},
		{Title: "circe", Authors: []string{"madeline miller"}},
		{Title: "Circe", Authors: []string{"Someone Else"}},
		{Title: "Circe and Me"},
	}, []Guess{g}, 2)
	if len(got) != 2 || got[0].Authors[0] != "Madeline Miller" || got[1].Authors[0] != "Someone Else" {
		t.Fatalf("%+v", got)
	}
}

// Titles set in very different sizes, from real covers as text readers return them: the layout names the wrong title.
var (
	monsters = []Block{{"SHIRT ALOO N", .073, .1, .032}, {"HE WHO FIGHTS", .208, .1, .052}, {"WITH", .271, .4, .019},
		{"IIIONSTER", .281, .1, .177}, {"DUNKLE MAGIE", .463, .3, .021}, {"TOR", .947, .4, .019}}
	carl    = []Block{{"DUNGEON", .054, .1, .109}, {"CRAWLER", .157, .1, .12}, {"DINNIMAN", .838, .1, .11}} // CARL and MATT unread
	bigCarl = []Block{{"DUNGEON", .054, .1, .09}, {"CRAWLER", .157, .1, .1}, {"CARL", .28, .1, .25}, {"MATT", .57, .1, .26}, {"DINNIMAN", .838, .1, .09}}
)

func TestScoreWithoutTheLayout(t *testing.T) {
	monstersBook := Candidate{Title: "He Who Fights with Monsters", Authors: []string{"Travis Deverell", "Shirtaloon"}}
	carlBook := Candidate{Title: "Dungeon Crawler Carl", Authors: []string{"Matt Dinniman"}}
	for name, c := range map[string]struct {
		blocks []Block
		right  Candidate
		wrong  []Candidate
	}{
		"monsters":          {monsters, monstersBook, []Candidate{carlBook, {Title: "He who Fights with Monsters", Authors: []string{"Francesco Artibani"}}}},
		"carl":              {carl, carlBook, []Candidate{monstersBook, {Title: "Carl's Doomsday Scenario", Authors: []string{"Matt Dinniman"}}}},
		"carl, big letters": {bigCarl, carlBook, []Candidate{monstersBook, {Title: "Carl's Doomsday Scenario", Authors: []string{"Matt Dinniman"}}}},
	} {
		g := ReadCover(c.blocks)
		if s := best(c.right, g.readings()); s < goodScore || s >= sureScore {
			t.Errorf("%s: right book: %v", name, s)
		}
		for _, w := range c.wrong {
			if s := best(w, g.readings()); s >= goodScore {
				t.Errorf("%s: %s by %s: %v", name, w.Title, w.Authors[0], s)
			}
		}
	}
	// A series name on the cover must not beat the book's own title.
	g := ReadCover([]Block{{"BOOK II OF THE RED RISING TRILOGY", .02, .1, .02}, {"GOLDEN SON", .3, .1, .1}, {"PIERCE BROWN", .8, .1, .06}})
	got := top([]Candidate{{Title: "Red Rising", Authors: []string{"Pierce Brown"}}, {Title: "Golden Son", Authors: []string{"Pierce Brown"}}}, g.readings(), 5)
	if got[0].Title != "Golden Son" {
		t.Errorf("series before title: %+v", got)
	}
}
