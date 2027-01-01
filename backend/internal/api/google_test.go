package api_test

import (
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"testing"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"

	"perch/backend/internal/api"
	"perch/backend/internal/auth"
	"perch/backend/internal/identify"
	"perch/backend/internal/store"
	"perch/backend/internal/testdb"
)

func TestGoogleSignIn(t *testing.T) {
	db := testdb.Pool(t)
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	google := oidc.NewVerifier("https://accounts.google.com", &oidc.StaticKeySet{PublicKeys: []crypto.PublicKey{key.Public()}}, &oidc.Config{ClientID: "perch"})
	h := api.Routes(api.Deps{Codes: []string{accessCode}, DB: db, Google: google})

	token := func(sub, secret string, change map[string]any) string {
		claims := map[string]any{"iss": "https://accounts.google.com", "aud": "perch", "sub": sub, "email": sub + "@example.com",
			"exp": time.Now().Add(time.Hour).Unix(), "nonce": hex.EncodeToString(auth.HashSecret(secret))}
		for k, v := range change {
			claims[k] = v
		}
		body, _ := json.Marshal(claims)
		text := base64.RawURLEncoding.EncodeToString([]byte(`{"alg":"RS256"}`)) + "." + base64.RawURLEncoding.EncodeToString(body)
		sum := sha256.Sum256([]byte(text))
		sig, err := rsa.SignPKCS1v15(nil, key, crypto.SHA256, sum[:])
		if err != nil {
			t.Fatal(err)
		}
		return text + "." + base64.RawURLEncoding.EncodeToString(sig)
	}
	signIn := func(secret, token string) int {
		t.Helper()
		var got struct{ Email string }
		return call(t, h, "POST", "/v1/google", secret, `{"idToken":"`+token+`"}`, &got)
	}
	books := func(secret string) map[string]string {
		t.Helper()
		var got []store.Shelf
		if code := call(t, h, "GET", "/v1/library", secret, "", &got); code != 200 {
			t.Fatalf("list: %d", code)
		}
		m := map[string]string{}
		for _, s := range got {
			m[s.Book.Title] = s.Status
		}
		return m
	}
	add := func(secret, title, status string) {
		t.Helper()
		id, err := store.SaveBook(context.Background(), db, identify.Candidate{Title: title, Authors: []string{"Somebody"}})
		if err != nil {
			t.Fatal(err)
		}
		if code := call(t, h, "POST", "/v1/library", secret, fmt.Sprintf(`{"bookId":%d,"status":%q}`, id, status), nil); code != 201 {
			t.Fatalf("add %s: %d", title, code)
		}
	}

	old, fresh, other := register(t, h), register(t, h), register(t, h)
	add(old, "Kept", "read")
	add(old, "Both", "read")
	add(fresh, "Both", "want")
	add(fresh, "New", "reading")
	add(other, "Theirs", "read")

	for name, bad := range map[string]string{
		"garbage":       "abc",
		"another app":   token("ann", old, map[string]any{"aud": "someone-else"}),
		"another phone": token("ann", fresh, nil),
		"expired":       token("ann", old, map[string]any{"exp": time.Now().Add(-time.Hour).Unix()}),
		"not Google":    token("ann", old, map[string]any{"iss": "https://evil.example"}),
	} {
		if code := signIn(old, bad); code != 400 {
			t.Errorf("%s: %d", name, code)
		}
	}

	if code := signIn(old, token("ann", old, nil)); code != 200 {
		t.Fatalf("first sign-in: %d", code)
	}
	if code := signIn(old, token("ann", old, nil)); code != 200 {
		t.Errorf("same again: %d", code)
	}
	if code := signIn(old, token("bob", old, nil)); code != 409 {
		t.Errorf("another account: %d", code)
	}
	// The new phone gets the account's books and brings its own; the account's entry wins over a fresh scan.
	if code := signIn(fresh, token("ann", fresh, nil)); code != 200 {
		t.Fatalf("new phone: %d", code)
	}
	for _, secret := range []string{old, fresh} {
		if got := books(secret); len(got) != 3 || got["Kept"] != "read" || got["Both"] != "read" || got["New"] != "reading" {
			t.Errorf("after: %v", got)
		}
	}
	if got := books(other); len(got) != 1 || got["Theirs"] != "read" {
		t.Errorf("somebody else's Library changed: %v", got)
	}
}
