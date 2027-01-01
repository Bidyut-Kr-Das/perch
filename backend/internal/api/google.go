package api

import (
	"context"
	"encoding/hex"
	"errors"
	"log"
	"net/http"
	"strings"

	"github.com/coreos/go-oidc/v3/oidc"

	"perch/backend/internal/auth"
	"perch/backend/internal/store"
)

// NewGoogle checks Google's ID tokens: signed by Google, not expired, and made for clientID.
func NewGoogle(clientID string) *oidc.IDTokenVerifier {
	keys := oidc.NewRemoteKeySet(context.Background(), "https://www.googleapis.com/oauth2/v3/certs")
	return oidc.NewVerifier("https://accounts.google.com", keys, &oidc.Config{ClientID: clientID})
}

// googleSignIn ties the caller's Library to a Google account, so another phone can find it again.
// 400, never 401, for a bad token: 401 tells the phone that the server does not know its key.
func (d Deps) googleSignIn(w http.ResponseWriter, r *http.Request) {
	if d.Google == nil {
		writeErr(w, http.StatusServiceUnavailable, "Google sign-in is not set up")
		return
	}
	var in struct{ IDToken string }
	if !readJSON(w, r, &in) {
		return
	}
	token, err := d.Google.Verify(r.Context(), in.IDToken)
	// The nonce is the hash of this phone's secret, so a token caught elsewhere is of no use with another key.
	secret := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	if err == nil && token.Nonce != hex.EncodeToString(auth.HashSecret(secret)) {
		err = errors.New("made for another phone")
	}
	var claims struct{ Email string }
	if err == nil {
		err = token.Claims(&claims)
	}
	if err != nil {
		log.Print("google: ", err)
		writeErr(w, http.StatusBadRequest, "not a valid Google sign-in")
		return
	}
	err = store.LinkGoogle(r.Context(), d.DB, auth.UserID(r.Context()), token.Subject, claims.Email)
	if errors.Is(err, store.ErrOtherAccount) {
		writeErr(w, http.StatusConflict, "this Library belongs to another Google account")
		return
	}
	if err != nil {
		fail(w, r, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"email": claims.Email})
}
