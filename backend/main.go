// Perch backend: one Go server (standard library only), deployed to Vercel from this folder.
package main

import (
	"log"
	"net/http"
	"os"
)

func routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.Write([]byte(`{"ok":true}`))
	})
	return mux
}

func main() {
	port := os.Getenv("PORT") // Vercel sets PORT; 8080 for local runs.
	if port == "" {
		port = "8080"
	}
	log.Fatal(http.ListenAndServe(":"+port, routes()))
}
