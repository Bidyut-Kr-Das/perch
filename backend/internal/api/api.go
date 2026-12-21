// Package api is the HTTP surface: JSON in, JSON out.
package api

import (
	"context"
	"encoding/json"
	"errors"
	"log"
	"net/http"

	"github.com/jackc/pgx/v5/pgxpool"

	"perch/backend/internal/auth"
	"perch/backend/internal/identify"
	"perch/backend/internal/store"
)

type Deps struct {
	DB       *pgxpool.Pool
	Identify *identify.Pipeline
}

func Routes(d Deps) http.Handler {
	private := http.NewServeMux()
	private.HandleFunc("POST /v1/identify", d.identify)
	private.HandleFunc("GET /v1/library", d.listLibrary)
	private.HandleFunc("POST /v1/library", d.addToLibrary)
	private.HandleFunc("PATCH /v1/library/{id}", d.updateLibrary)
	private.HandleFunc("POST /v1/library/{id}", d.updateLibrary) // for clients that cannot send PATCH
	private.HandleFunc("DELETE /v1/library/{id}", d.deleteFromLibrary)

	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) { writeJSON(w, http.StatusOK, map[string]bool{"ok": true}) })
	mux.HandleFunc("POST /v1/devices", d.createDevice)
	mux.Handle("/v1/", auth.Middleware(
		func(ctx context.Context, hash []byte) (int64, error) {
			id, err := store.UserBySecretHash(ctx, d.DB, hash)
			if err != nil {
				log.Print("auth: ", err)
			}
			return id, err
		},
		func(w http.ResponseWriter, status int) { writeErr(w, status, http.StatusText(status)) },
	)(private))
	return mux
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

// fail logs what went wrong and tells the phone nothing about the inside.
func fail(w http.ResponseWriter, r *http.Request, err error) {
	log.Printf("%s %s: %v", r.Method, r.URL.Path, err)
	writeErr(w, http.StatusInternalServerError, "something went wrong")
}

// readJSON fills v from the body, or answers 400 or 413 itself and returns false.
func readJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(v)
	var tooBig *http.MaxBytesError
	switch {
	case err == nil:
		return true
	case errors.As(err, &tooBig):
		writeErr(w, http.StatusRequestEntityTooLarge, "request too large")
	default:
		writeErr(w, http.StatusBadRequest, "not valid JSON")
	}
	return false
}
