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
	h := api.Routes(api.Deps{Codes: cfg.AccessCodes, DB: db, Identify: &identify.Pipeline{Stored: store.Books{DB: db}, Sources: sources, Covers: &identify.AppleBooks{}}})
	log.Print("listening on :", cfg.Port)
	log.Fatal(http.ListenAndServe(":"+cfg.Port, h))
}
