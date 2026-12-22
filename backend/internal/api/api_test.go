package api_test

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"perch/backend/internal/api"
)

const accessCode = "friend-code-123"

// call sends a JSON request to h and decodes the JSON answer into out (skipped when nil).
func call(t *testing.T, h http.Handler, method, path, secret, body string, out any) int {
	t.Helper()
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	r.Header.Set("X-Perch-Code", accessCode)
	if secret != "" {
		r.Header.Set("Authorization", "Bearer "+secret)
	}
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	if out != nil {
		if err := json.Unmarshal(w.Body.Bytes(), out); err != nil {
			t.Fatalf("%s %s: %d %q", method, path, w.Code, w.Body.String())
		}
	}
	return w.Code
}

func newSecret() string {
	b := make([]byte, 32)
	rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}

// register makes a new device and returns its secret.
func register(t *testing.T, h http.Handler) string {
	t.Helper()
	s := newSecret()
	if code := call(t, h, "POST", "/v1/devices", "", `{"secret":"`+s+`"}`, nil); code != 200 {
		t.Fatalf("register: %d", code)
	}
	return s
}

func TestAccessCode(t *testing.T) {
	ask := func(codes []string, path, code string) int {
		r := httptest.NewRequest("GET", path, nil)
		r.Header.Set("X-Perch-Code", code)
		w := httptest.NewRecorder()
		api.Routes(api.Deps{Codes: codes}).ServeHTTP(w, r)
		return w.Code
	}
	two := []string{"code-of-ann", "code-of-bob"}
	for _, c := range []struct {
		name       string
		codes      []string
		path, code string
		want       int
	}{
		{"first code", two, "/v1/library", "code-of-ann", 401}, // let in, and then asked for its device key
		{"second code", two, "/v1/library", "code-of-bob", 401},
		{"wrong", two, "/v1/library", "code-of-eve", 403},
		{"none", two, "/v1/library", "", 403},
		{"registering", two, "/v1/devices", "", 403},
		{"no codes set up", nil, "/v1/library", "", 403},
		{"health is open", two, "/health", "", 200},
	} {
		if got := ask(c.codes, c.path, c.code); got != c.want {
			t.Errorf("%s: %d, want %d", c.name, got, c.want)
		}
	}
}
