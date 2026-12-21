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
