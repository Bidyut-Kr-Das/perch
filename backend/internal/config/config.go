// Package config reads settings from the environment, and from backend/.env on a developer machine.
package config

import (
	"bufio"
	"os"
	"path/filepath"
	"strings"
)

type Config struct {
	DatabaseURL       string // direct connection: migrations and tests
	DatabaseURLPooled string // what the server uses
	GoogleBooksKey    string
	GeminiKey         string
	GoogleClientID    string   // the web client ID; the app asks for tokens made for it
	AccessCodes       []string // one per person, so one can be taken back
	Port              string
}

func Load() Config {
	loadDotEnv()
	c := Config{
		DatabaseURL:       os.Getenv("DATABASE_URL"),
		DatabaseURLPooled: os.Getenv("DATABASE_URL_POOLED"),
		GoogleBooksKey:    os.Getenv("GOOGLE_BOOKS_API_KEY"),
		GeminiKey:         os.Getenv("GEMINI_API_KEY"),
		GoogleClientID:    os.Getenv("GOOGLE_WEB_OAUTH_CLIENT_ID"),
		Port:              os.Getenv("PORT"),
	}
	for _, code := range strings.Split(os.Getenv("ACCESS_CODES"), ",") {
		if code = strings.TrimSpace(code); code != "" { // an empty code would let everybody in
			c.AccessCodes = append(c.AccessCodes, code)
		}
	}
	if c.DatabaseURLPooled == "" {
		c.DatabaseURLPooled = c.DatabaseURL
	}
	if c.Port == "" {
		c.Port = "8080"
	}
	return c
}

// loadDotEnv applies the nearest .env in this folder or a parent (tests run in package folders).
// Variables that are already set win, so Vercel's settings are never overridden.
func loadDotEnv() {
	dir, err := os.Getwd()
	if err != nil {
		return
	}
	for {
		if f, err := os.Open(filepath.Join(dir, ".env")); err == nil {
			defer f.Close()
			for sc := bufio.NewScanner(f); sc.Scan(); {
				k, v, ok := strings.Cut(strings.TrimSpace(sc.Text()), "=")
				if k = strings.TrimSpace(k); !ok || k == "" || strings.HasPrefix(k, "#") {
					continue
				}
				if _, set := os.LookupEnv(k); !set {
					os.Setenv(k, strings.Trim(strings.TrimSpace(v), `"'`))
				}
			}
			return
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return
		}
		dir = parent
	}
}
