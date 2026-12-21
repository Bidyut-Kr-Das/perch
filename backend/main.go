// Perch backend: one Go server, deployed to Vercel from this folder.
package main

import (
	"log"
	"net/http"

	"perch/backend/internal/api"
	"perch/backend/internal/config"
)

func main() {
	cfg := config.Load()
	log.Fatal(http.ListenAndServe(":"+cfg.Port, api.Routes(api.Deps{})))
}
