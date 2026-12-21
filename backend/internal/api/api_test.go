package api_test

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// call sends a JSON request to h and decodes the JSON answer into out (skipped when nil).
func call(t *testing.T, h http.Handler, method, path, secret, body string, out any) int {
	t.Helper()
	r := httptest.NewRequest(method, path, strings.NewReader(body))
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
