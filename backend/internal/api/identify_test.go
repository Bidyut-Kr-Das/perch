package api_test

import (
	"context"
	"strings"
	"testing"

	"perch/backend/internal/api"
	"perch/backend/internal/identify"
	"perch/backend/internal/store"
	"perch/backend/internal/testdb"
)

type oneBook struct{}

func (oneBook) Search(context.Context, identify.Query) ([]identify.Candidate, error) {
	return []identify.Candidate{{Title: "Assassin's Quest", Authors: []string{"Robin Hobb"}}}, nil
}

func TestIdentifyRoute(t *testing.T) {
	db := testdb.Pool(t)
	h := api.Routes(api.Deps{Codes: []string{accessCode}, DB: db, Identify: &identify.Pipeline{Stored: store.Books{DB: db}, Sources: []identify.Source{oneBook{}}}})
	secret := register(t, h)
	var got struct {
		Stage      int
		Candidates []identify.Candidate
	}
	body := `{"blocks":[{"text":"ROBIN HOBB","top":0.08,"height":0.07},{"text":"Assassin's Quest","top":0.3,"height":0.11}]}`
	if code := call(t, h, "POST", "/v1/identify", secret, body, &got); code != 200 || got.Stage != 2 || len(got.Candidates) != 1 || got.Candidates[0].BookID == 0 {
		t.Fatalf("%d %+v", code, got)
	}
	// It was kept, so the next scan of the same cover needs no outside search.
	id := got.Candidates[0].BookID
	if code := call(t, h, "POST", "/v1/identify", secret, body, &got); code != 200 || got.Stage != 1 || got.Candidates[0].BookID != id {
		t.Fatalf("second scan: %d %+v", code, got)
	}
	if code := call(t, h, "POST", "/v1/identify", secret, `{"barcode":"`+strings.Repeat("9", 1<<20)+`"}`, nil); code != 413 {
		t.Errorf("huge body: %d", code)
	}
	for photo, want := range map[string]int{"\xff\xd8\xff\xe0 a photo": 200, "<html>": 400, "\xff\xd8\xff" + strings.Repeat("9", 2<<20): 413} {
		if code := call(t, h, "POST", "/v1/identify/photo", secret, photo, nil); code != want {
			t.Errorf("photo %.10q: %d, want %d", photo, code, want)
		}
	}
	if code := call(t, h, "POST", "/v1/identify/photo", "", "", nil); code != 401 {
		t.Errorf("photo without secret: %d", code)
	}
	if code := call(t, h, "POST", "/v1/identify", "", body, nil); code != 401 {
		t.Errorf("no secret: %d", code)
	}
}
