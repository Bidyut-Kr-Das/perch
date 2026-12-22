package api_test

import (
	"sync"
	"testing"

	"perch/backend/internal/api"
	"perch/backend/internal/testdb"
)

func TestHealth(t *testing.T) {
	var got struct{ OK bool }
	if code := call(t, api.Routes(api.Deps{}), "GET", "/health", "", "", &got); code != 200 || !got.OK {
		t.Fatalf("%d %v", code, got)
	}
}

func TestDevices(t *testing.T) {
	h := api.Routes(api.Deps{Codes: []string{accessCode}, DB: testdb.Pool(t)})
	secret := newSecret()
	body := `{"secret":"` + secret + `"}`
	var first, again struct{ UserID int64 }
	if code := call(t, h, "POST", "/v1/devices", "", body, &first); code != 200 || first.UserID == 0 {
		t.Fatalf("register: %d %+v", code, first)
	}
	// A retried registration (the first answer got lost) is the same user, not a second one.
	if code := call(t, h, "POST", "/v1/devices", "", body, &again); code != 200 || again != first {
		t.Fatalf("again: %d %+v", code, again)
	}
	// Two at once are one user too.
	twice := `{"secret":"` + newSecret() + `"}`
	var ids [3]struct{ UserID int64 }
	var wg sync.WaitGroup
	for i := range ids {
		wg.Go(func() {
			if code := call(t, h, "POST", "/v1/devices", "", twice, &ids[i]); code != 200 {
				t.Errorf("at once: %d", code)
			}
		})
	}
	wg.Wait()
	if ids[0].UserID == 0 || ids[0] != ids[1] || ids[1] != ids[2] {
		t.Errorf("at once: %v", ids)
	}
	for _, bad := range []string{`{"secret":"short"}`, `{}`, `not json`} {
		if code := call(t, h, "POST", "/v1/devices", "", bad, nil); code != 400 {
			t.Errorf("%s: %d", bad, code)
		}
	}
	if code := call(t, h, "GET", "/v1/library", secret, "", nil); code != 200 {
		t.Errorf("known secret: %d", code)
	}
	for _, s := range []string{"", newSecret(), "bad"} {
		if code := call(t, h, "GET", "/v1/library", s, "", nil); code != 401 {
			t.Errorf("secret %q: %d", s, code)
		}
	}
}
