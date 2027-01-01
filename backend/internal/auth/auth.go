// Package auth knows a phone by the random secret it made on first open. Signing in with Google is optional (package api).
package auth

import (
	"context"
	"crypto/sha256"
	"net/http"
	"regexp"
	"strings"
)

// 32 random bytes as base64url without padding.
var secretShape = regexp.MustCompile(`^[A-Za-z0-9_-]{43}$`)

func ValidSecret(s string) bool { return secretShape.MatchString(s) }

// HashSecret is what gets stored. A plain hash is enough: the secret is 256 random bits, not a password.
func HashSecret(s string) []byte {
	h := sha256.Sum256([]byte(s))
	return h[:]
}

type userKey struct{}

func UserID(ctx context.Context) int64 {
	id, _ := ctx.Value(userKey{}).(int64)
	return id
}

// Middleware lets a request through only with a known bearer secret. lookup returns 0 for an unknown one.
// deny writes the refusal, so the wording and format stay with the API.
func Middleware(lookup func(ctx context.Context, hash []byte) (int64, error), deny func(w http.ResponseWriter, status int)) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			secret, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
			if !ok || !ValidSecret(secret) {
				deny(w, http.StatusUnauthorized)
				return
			}
			id, err := lookup(r.Context(), HashSecret(secret))
			if err != nil {
				deny(w, http.StatusInternalServerError)
				return
			}
			if id == 0 {
				deny(w, http.StatusUnauthorized)
				return
			}
			next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), userKey{}, id)))
		})
	}
}
