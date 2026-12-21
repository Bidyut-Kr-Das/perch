package api

import (
	"net/http"

	"perch/backend/internal/auth"
	"perch/backend/internal/store"
)

func (d Deps) createDevice(w http.ResponseWriter, r *http.Request) {
	var in struct{ Secret string }
	if !readJSON(w, r, &in) {
		return
	}
	if !auth.ValidSecret(in.Secret) {
		writeErr(w, http.StatusBadRequest, "secret must be 32 random bytes in base64url")
		return
	}
	id, err := store.CreateDevice(r.Context(), d.DB, auth.HashSecret(in.Secret))
	if err != nil {
		fail(w, r, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]int64{"userId": id})
}
