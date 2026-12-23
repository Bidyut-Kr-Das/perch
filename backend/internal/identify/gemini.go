package identify

import (
	"bytes"
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

// Gemini looks at the photo of a cover, for lettering that no text reader can read.
// A zero BaseURL means the real service.
type Gemini struct{ BaseURL, Key string }

// Asked in order, until one answers. The free tier is often busy, and there the bigger models take over 10 seconds.
// The last name always points to a current model, for when the others are switched off.
var geminiModels = []string{"gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest"}

const geminiTime = 11 * time.Second // for all models together

const geminiPrompt = "This photo shows a book. Which book is it? Give the title and the author as they are printed, without subtitle or praise. " +
	"Give the series and the number in it only when the cover says so. " +
	"On the back of a book, other books by the author can be listed: those are not the answer. Leave empty what you cannot tell."

func (g Gemini) Read(ctx context.Context, jpeg []byte) (Guess, error) {
	type object = map[string]any
	text := object{"type": "STRING"}
	body, err := json.Marshal(object{
		"contents": []object{{"parts": []object{
			{"inline_data": object{"mime_type": "image/jpeg", "data": jpeg}}, // []byte becomes base64
			{"text": geminiPrompt},
		}}},
		"generationConfig": object{
			"responseMimeType": "application/json",
			"responseSchema": object{"type": "OBJECT", "required": []string{"title", "author"},
				"properties": object{"title": text, "author": text, "series": text, "seriesNumber": text}},
		},
	})
	if err != nil {
		return Guess{}, err
	}
	ctx, cancel := context.WithTimeout(ctx, geminiTime)
	defer cancel()
	var errs []error
	for _, model := range geminiModels {
		guess, err := g.ask(ctx, model, body)
		if err == nil {
			return guess, nil
		}
		errs = append(errs, fmt.Errorf("%s: %w", model, err))
	}
	return Guess{}, errors.Join(errs...)
}

func (g Gemini) ask(ctx context.Context, model string, body []byte) (Guess, error) {
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	address := cmp.Or(g.BaseURL, "https://generativelanguage.googleapis.com/v1beta") + "/models/" + model + ":generateContent"
	r, err := http.NewRequestWithContext(ctx, http.MethodPost, address, bytes.NewReader(body))
	if err != nil {
		return Guess{}, err
	}
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("x-goog-api-key", g.Key)
	res, err := http.DefaultClient.Do(r)
	if err != nil {
		return Guess{}, err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return Guess{}, fmt.Errorf("status %d", res.StatusCode)
	}
	var out struct {
		Candidates []struct {
			Content struct{ Parts []struct{ Text string } }
		}
	}
	if err := json.NewDecoder(io.LimitReader(res.Body, 1<<20)).Decode(&out); err != nil {
		return Guess{}, err
	}
	if len(out.Candidates) == 0 || len(out.Candidates[0].Content.Parts) == 0 {
		return Guess{}, errors.New("no answer")
	}
	parts := out.Candidates[0].Content.Parts
	var read struct{ Title, Author, Series, SeriesNumber string }
	if err := json.Unmarshal([]byte(parts[len(parts)-1].Text), &read); err != nil {
		return Guess{}, err
	}
	for _, s := range []*string{&read.Title, &read.Author, &read.Series, &read.SeriesNumber} {
		if *s = strings.TrimSpace(*s); strings.EqualFold(*s, "null") {
			*s = ""
		}
	}
	return Guess{Title: read.Title, Author: read.Author, Series: read.Series, SeriesNumber: read.SeriesNumber}, nil
}
