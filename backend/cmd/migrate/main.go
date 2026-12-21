// Command migrate applies new database migrations: go run ./cmd/migrate
package main

import (
	"context"
	"log"

	"github.com/jackc/pgx/v5/pgxpool"

	"perch/backend/internal/config"
	"perch/backend/internal/store"
)

func main() {
	url := config.Load().DatabaseURL
	if url == "" {
		log.Fatal("DATABASE_URL is not set")
	}
	ctx := context.Background()
	db, err := pgxpool.New(ctx, url)
	if err != nil {
		log.Fatal("could not open the database")
	}
	defer db.Close()
	applied, err := store.Migrate(ctx, db)
	for _, name := range applied {
		log.Println("applied", name)
	}
	if err != nil {
		log.Fatal(err)
	}
	if len(applied) == 0 {
		log.Println("nothing to apply")
	}
}
