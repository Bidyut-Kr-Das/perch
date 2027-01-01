// Perch backend: one Go server, deployed to Vercel from this folder.
package main

import (
	"context"
	"log"
	"net/http"

	"perch/backend/internal/api"
	"perch/backend/internal/config"
	"perch/backend/internal/identify"
	"perch/backend/internal/store"
)

func main() {
	cfg := config.Load()
	if cfg.DatabaseURLPooled == "" {
		log.Fatal("DATABASE_URL_POOLED is not set")
	}
	if len(cfg.AccessCodes) == 0 {
		log.Fatal("ACCESS_CODES is not set")
	}
	db, err := store.Open(context.Background(), cfg.DatabaseURLPooled)
	if err != nil {
		log.Fatal(err)
	}
	// Open Library first: one entry per book, where Google lists every edition.
	sources := []identify.Source{identify.OpenLibrary{}}
	if cfg.GoogleBooksKey != "" { // without a key Google allows no searches at all
		sources = append(sources, identify.GoogleBooks{Key: cfg.GoogleBooksKey})
	}
	books := &identify.Pipeline{Stored: store.Books{DB: db}, Sources: sources, Covers: &identify.AppleBooks{}, Amazon: &identify.Amazon{}}
	if cfg.GeminiKey != "" { // without a key the phone is never asked for a photo
		books.Reader = identify.Gemini{Key: cfg.GeminiKey}
	}
	deps := api.Deps{Codes: cfg.AccessCodes, DB: db, Identify: books}
	if cfg.GoogleClientID != "" {
		deps.Google = api.NewGoogle(cfg.GoogleClientID)
	}
	h := api.Routes(deps)
	log.Print("listening on :", cfg.Port)
	log.Fatal(http.ListenAndServe(":"+cfg.Port, h))
}
