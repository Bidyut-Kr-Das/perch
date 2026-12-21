// Perch backend: one Go server, deployed to Vercel from this folder.
package main

import (
	"context"
	"log"
	"net/http"

	"github.com/jackc/pgx/v5/pgxpool"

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
	db, err := pgxpool.New(context.Background(), cfg.DatabaseURLPooled)
	if err != nil {
		log.Fatal("could not open the database") // the error can quote the URL, password included
	}
	var sources []identify.Source
	if cfg.GoogleBooksKey != "" { // without a key Google allows no searches at all
		sources = append(sources, identify.GoogleBooks{Key: cfg.GoogleBooksKey})
	}
	sources = append(sources, identify.OpenLibrary{})
	h := api.Routes(api.Deps{DB: db, Identify: &identify.Pipeline{Stored: store.Books{DB: db}, Sources: sources}})
	log.Print("listening on :", cfg.Port)
	log.Fatal(http.ListenAndServe(":"+cfg.Port, h))
}
